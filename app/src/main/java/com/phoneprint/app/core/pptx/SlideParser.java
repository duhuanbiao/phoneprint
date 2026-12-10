package com.phoneprint.app.core.pptx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.graphics.RectF;

import com.phoneprint.app.core.font.FontLibrary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把一张幻灯片（含版式、母版的继承关系）解析成可绘制的节点列表。
 *
 * <p>OOXML 的继承链是 slide → slideLayout → slideMaster：形状在 slide 里只写差异，
 * 颜色、字体、项目符号、占位符位置大量来自版式与母版。只读 slide 会丢掉背景、
 * 标题样式、项目符号与主题色，所以三层都读，按「子优先」合并。
 */
final class SlideParser {

    /** 主题：颜色表 + 字体表。 */
    static final class Theme {
        final Map<String, Integer> colors = new HashMap<>();
        String majorLatin, majorEa, minorLatin, minorEa;

        int color(String scheme, int def) {
            Integer c = colors.get(scheme);
            return c == null ? def : c;
        }
    }

    private final FontLibrary fonts;
    private final Theme theme = new Theme();
    /** 关系：rId → zip 内的路径。 */
    private final Map<String, String> rels = new HashMap<>();
    private final Map<String, byte[]> zip;
    private final Map<String, Bitmap> images;

    /** 版式/母版里各占位符类型的默认段落样式。 */
    private final Map<String, List<SlideNode.TextBlock>> layoutSamples = new HashMap<>();
    private final Map<String, List<SlideNode.TextBlock>> masterSamples = new HashMap<>();
    /** 版式/母版里占位符的位置，用于幻灯片占位符没写 xfrm 的情况。 */
    private final Map<String, RectF> layoutFrames = new HashMap<>();
    private final Map<String, RectF> masterFrames = new HashMap<>();

    SlideParser(Map<String, byte[]> zip, FontLibrary fonts, Map<String, Bitmap> images) {
        this.zip = zip;
        this.fonts = fonts;
        this.images = images;
    }

    Theme theme() {
        return theme;
    }

    /* ---------------- 主题 ---------------- */

    void parseTheme(String path) {
        XNode root = XNode.parse(zip.get(path));
        if (root == null) return;
        XNode scheme = root.find("clrScheme");
        if (scheme != null) {
            for (XNode slot : scheme.children) {
                // 每个槽位下可能是 srgbClr 或 sysClr
                XNode color = slot.childOf("srgbClr", "sysClr");
                if (color == null) continue;
                int c;
                if ("sysClr".equals(color.name)) {
                    c = PptXml.rgb(color.attr("lastClr"));
                    if (c == -1) c = 0xFF000000;
                } else {
                    c = PptXml.rgb(color.attr("val"));
                }
                if (c != -1) theme.colors.put(slot.name, c);
            }
        }
        XNode fontScheme = root.find("fontScheme");
        if (fontScheme != null) {
            readFontSet(fontScheme.child("majorFont"), true);
            readFontSet(fontScheme.child("minorFont"), false);
        }
    }

    private void readFontSet(XNode fontSet, boolean major) {
        if (fontSet == null) return;
        String latin = typefaceOf(fontSet.child("latin"));
        String ea = typefaceOf(fontSet.child("ea"));
        // 很多文档的 a:ea 是空的，中文只写在 <a:font script="Hans">
        List<XNode> scriptFonts = fontSet.children("font");
        for (XNode f : scriptFonts) {
            String script = f.attr("script");
            if ("Hans".equals(script) || "Hant".equals(script)) {
                String tf = typefaceOf(f);
                if (tf != null) {
                    ea = tf;
                    break;
                }
            }
        }
        if (major) {
            theme.majorLatin = latin;
            theme.majorEa = ea;
        } else {
            theme.minorLatin = latin;
            theme.minorEa = ea;
        }
    }

    private static String typefaceOf(XNode node) {
        if (node == null) return null;
        String tf = node.attr("typeface");
        if (tf == null || tf.isEmpty() || tf.startsWith("+")) return null;
        return tf;
    }

    /* ---------------- 关系 ---------------- */

    /** 读某个部件的关系表（路径已归一化成 zip 内绝对路径）。 */
    void parseRels(String relsPath) {
        XNode root = XNode.parse(zip.get(relsPath));
        if (root == null) return;
        for (XNode r : root.children("Relationship")) {
            String id = r.attr("Id");
            String target = r.attr("Target");
            if (id == null || target == null) continue;
            // 外部链接（http、文件路径）与渲染无关，跳过
            if ("External".equals(r.attr("TargetMode"))) continue;
            rels.put(id, resolve(relsPath, target));
        }
    }

    /**
     * 关系里的 Target 相对 rels 文件所在目录：ppt/slides/_rels/slide1.xml.rels 里
     * 的 ../media/image1.png 表示 ppt/media/image1.png。
     */
    static String resolve(String relsPath, String target) {
        if (target == null) return null;
        if (target.startsWith("/")) return target.substring(1);
        int idx = relsPath == null ? -1 : relsPath.lastIndexOf("/_rels/");
        String base = idx >= 0 ? relsPath.substring(0, idx) : "";
        List<String> parts = new ArrayList<>();
        if (!base.isEmpty()) {
            for (String s : base.split("/")) if (!s.isEmpty()) parts.add(s);
        }
        for (String s : target.split("/")) {
            if (s.isEmpty() || ".".equals(s)) continue;
            if ("..".equals(s)) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else {
                parts.add(s);
            }
        }
        return String.join("/", parts);
    }

    static String relsPathOf(String partPath) {
        int slash = partPath.lastIndexOf('/');
        String dir = slash < 0 ? "" : partPath.substring(0, slash);
        String name = slash < 0 ? partPath : partPath.substring(slash + 1);
        return (dir.isEmpty() ? "" : dir + "/") + "_rels/" + name + ".rels";
    }

    /* ---------------- 幻灯片 ---------------- */

    static final class Slide {
        final List<SlideNode> nodes = new ArrayList<>();
        int background = 0xFFFFFFFF;
        int gradStart = -1, gradEnd = -1;
        float gradAngle;
    }

    Slide parseSlide(String slidePath, String layoutPath, String masterPath) {
        Slide slide = new Slide();
        // 母版 → 版式 → 幻灯片，背景逐层覆盖，形状只取本页
        if (masterPath != null) {
            parseRels(relsPathOf(masterPath));
            readSamples(masterPath, masterSamples, masterFrames);
            readBackground(masterPath, slide, false);
        }
        if (layoutPath != null) {
            parseRels(relsPathOf(layoutPath));
            readSamples(layoutPath, layoutSamples, layoutFrames);
            readBackground(layoutPath, slide, true);
        }
        parseRels(relsPathOf(slidePath));
        readBackground(slidePath, slide, true);
        XNode root = XNode.parse(zip.get(slidePath));
        if (root != null) {
            XNode tree = root.find("spTree");
            if (tree != null) {
                for (XNode child : tree.children) {
                    if (!child.isShapeNode()) continue;
                    SlideNode n = readNode(child, false);
                    if (n != null) slide.nodes.add(n);
                }
            }
        }
        return slide;
    }

    /* ---------------- 背景 ---------------- */

    private void readBackground(String path, Slide slide, boolean override) {
        XNode root = XNode.parse(zip.get(path));
        if (root == null) return;
        XNode bg = root.find("bg");
        if (bg == null) return;
        XNode bgPr = bg.child("bgPr");
        if (bgPr != null) {
            XNode fill = bgPr.childOf("solidFill", "gradFill");
            if (fill != null) applyBackground(fill, slide, override);
        }
        XNode bgRef = bg.child("bgRef");
        if (bgRef != null) {
            XNode color = bgRef.childOf("schemeClr", "srgbClr");
            if (color != null) {
                int c = colorOf(color, -1);
                if (c != -1 && override) {
                    slide.background = c;
                    slide.gradStart = -1;
                }
            }
        }
    }

    private void applyBackground(XNode fill, Slide slide, boolean override) {
        if ("solidFill".equals(fill.name)) {
            int c = colorOf(fill.childOf("schemeClr", "srgbClr"), -1);
            if (c != -1 && (override || slide.background == 0xFFFFFFFF)) {
                slide.background = c;
                slide.gradStart = -1;
            }
        } else {
            int[] g = gradientOf(fill);
            if (g != null && (override || slide.gradStart == -1)) {
                slide.gradStart = g[0];
                slide.gradEnd = g[1];
                slide.gradAngle = g[2];
            }
        }
    }

    /* ---------------- 节点 ---------------- */

    private SlideNode readNode(XNode node, boolean inGroup) {
        switch (node.name) {
            case "sp":
            case "cxnSp":     // 连线：结构与 sp 相同（spPr + prstGeom=line），按形状读
                return readShape(node);
            case "pic":
                return readPicture(node);
            case "graphicFrame":
                return readTable(node);
            case "grpSp":
                return readGroup(node);
            default:
                return null;
        }
    }

    private SlideNode readGroup(XNode node) {
        SlideNode g = new SlideNode();
        g.kind = SlideNode.GROUP;
        XNode grpSpPr = node.child("grpSpPr");
        XNode xfrm = grpSpPr == null ? null : grpSpPr.child("xfrm");
        if (xfrm == null) return null;
        float[] off = xfrmOffset(xfrm);
        float[] ext = xfrmExtent(xfrm);
        float[] chOff = xfrmChildOffset(xfrm);
        float[] chExt = xfrmChildExtent(xfrm);
        g.frame = new RectF(off[0], off[1], off[0] + ext[0], off[1] + ext[1]);
        g.rotation = rotOf(xfrm);
        g.flipH = xfrm.boolAttr("flipH", false);
        g.flipV = xfrm.boolAttr("flipV", false);

        float chW = chExt[0] > 0f ? chExt[0] : Math.max(1f, ext[0]);
        float chH = chExt[1] > 0f ? chExt[1] : Math.max(1f, ext[1]);
        float sx = ext[0] / chW;
        float sy = ext[1] / chH;

        List<SlideNode> kids = new ArrayList<>();
        for (XNode child : node.children) {
            if (!child.isShapeNode()) continue;
            SlideNode n = readNode(child, true);
            if (n == null) continue;
            mapIntoGroup(n, sx, sy, chOff[0], chOff[1], off[0], off[1]);
            kids.add(n);
        }
        g.children.addAll(kids);
        // 组合内的文本量纲（字号、行距）也要按同一比例缩放，
        // 否则缩放后的组合里文字大小与形状对不上。
        if (sx != 1f || sy != 1f) {
            float k = (sx + sy) / 2f;
            scaleTexts(g, k);
        }
        return g;
    }

    private void mapIntoGroup(SlideNode n, float sx, float sy,
                              float chX, float chY, float offX, float offY) {
        RectF f = n.frame;
        float l = offX + (f.left - chX) * sx;
        float t = offY + (f.top - chY) * sy;
        float r = offX + (f.right - chX) * sx;
        float b = offY + (f.bottom - chY) * sy;
        n.frame = new RectF(Math.min(l, r), Math.min(t, b), Math.max(l, r), Math.max(t, b));
        for (SlideNode c : n.children) {
            mapIntoGroup(c, sx, sy, chX, chY, offX, offY);
        }
    }

    private void scaleTexts(SlideNode n, float k) {
        for (SlideNode.TextBlock tb : n.texts) {
            tb.indent *= k;
            tb.hanging *= k;
            tb.spaceBefore *= k;
            tb.spaceAfter *= k;
            if (tb.lineExact > 0f) tb.lineExact *= k;
            tb.defSize *= k;
            for (SlideNode.Span s : tb.spans) s.size *= k;
        }
        for (SlideNode c : n.children) scaleTexts(c, k);
    }

    private SlideNode readShape(XNode node) {
        SlideNode n = new SlideNode();
        n.kind = SlideNode.SHAPE;

        XNode nvSpPr = node.child("nvSpPr");
        boolean isTextBox = false;
        String phType = null;
        if (nvSpPr != null) {
            XNode cNvSpPr = nvSpPr.child("cNvSpPr");
            isTextBox = cNvSpPr != null && cNvSpPr.boolAttr("txBox", false);
            XNode ph = nvSpPr.find("ph");
            if (ph != null) {
                phType = ph.attr("type");
                if (phType == null) phType = "body";
            }
        }

        XNode spPr = node.child("spPr");
        if (spPr != null) {
            RectF frame = readFrame(spPr.child("xfrm"));
            if (frame == null && phType != null) {
                frame = placeholderFrame(phType);
            }
            if (frame == null) return null;
            n.frame = frame;
            XNode xfrm = spPr.child("xfrm");
            if (xfrm != null) {
                n.rotation = rotOf(xfrm);
                n.flipH = xfrm.boolAttr("flipH", false);
                n.flipV = xfrm.boolAttr("flipV", false);
            }
            readGeometry(spPr, n);
            readFill(spPr, n);
            readLine(spPr.child("ln"), n);
        } else if (phType != null) {
            RectF frame = placeholderFrame(phType);
            if (frame == null) return null;
            n.frame = frame;
        } else {
            return null;
        }

        XNode txBody = node.child("txBody");
        if (txBody != null) {
            // 自动形状的内边距默认是 0.175in（12.6pt），文本框是 0.1in（7.2pt）。
            // 先按形状类型铺默认值，bodyPr 里显式写的再覆盖。
            if (!isTextBox) {
                n.insL = 12.6f;
                n.insR = 12.6f;
                n.insT = 4.8f;
                n.insB = 4.8f;
                // 自动形状的文字默认垂直居中（PowerPoint 的「形状」预设值），
                // 文本框则是顶对齐。统一按顶对齐会让形状里的字整体上移半个高度
                // （实测菱形/三角形偏 30pt）。
                n.anchor = 1;
            }
            readBodyPr(txBody.child("bodyPr"), n);
            List<SlideNode.TextBlock> blocks = readParagraphs(txBody, "lstStyle");
            if (!blocks.isEmpty()) {
                if (phType != null) applyPlaceholderDefaults(blocks, phType);
                n.texts.addAll(blocks);
            }
        }
        if (n.frame.width() <= 0f || n.frame.height() <= 0f) {
            // 连线是「宽或高为 0」的退化矩形（水平/垂直线），必须保留；
            // 其他形状为 0 尺寸说明解析失败，跳过。
            boolean isLineShape = "line".equals(n.prst) || "straightConnector1".equals(n.prst)
                    || "bentConnector3".equals(n.prst);
            if (!isLineShape) {
                if (n.frame.width() <= 0f) return null;
                n.frame.bottom = n.frame.top + Math.max(12f, n.frame.width() * 0.1f);
            }
        }
        return n;
    }

    private RectF placeholderFrame(String type) {
        RectF f = layoutFrames.get(type);
        if (f == null) f = masterFrames.get(type);
        return f == null ? null : new RectF(f);
    }

    private SlideNode readPicture(XNode node) {
        SlideNode n = new SlideNode();
        n.kind = SlideNode.PICTURE;
        XNode spPr = node.child("spPr");
        RectF frame = spPr == null ? null : readFrame(spPr.child("xfrm"));
        if (frame == null) return null;
        n.frame = frame;
        XNode xfrm = spPr.child("xfrm");
        if (xfrm != null) {
            n.rotation = rotOf(xfrm);
            n.flipH = xfrm.boolAttr("flipH", false);
            n.flipV = xfrm.boolAttr("flipV", false);
        }
        XNode blipFill = node.child("blipFill");
        if (blipFill != null) {
            XNode blip = blipFill.child("blip");
            if (blip != null) {
                String embed = blip.attr("embed");
                if (embed != null) n.bitmap = loadImage(rels.get(embed));
            }
            XNode srcRect = blipFill.child("srcRect");
            if (srcRect != null) {
                n.cropL = pct(srcRect.attr("l"));
                n.cropT = pct(srcRect.attr("t"));
                n.cropR = pct(srcRect.attr("r"));
                n.cropB = pct(srcRect.attr("b"));
            }
        }
        if (n.bitmap == null) return null;
        return n;
    }

    private static float pct(String v) {
        if (v == null || v.isEmpty()) return 0f;
        try {
            return Float.parseFloat(v.trim()) / 100000f;
        } catch (Exception e) {
            return 0f;
        }
    }

    /* ---------------- 表格 ---------------- */

    private SlideNode readTable(XNode node) {
        XNode graphic = node.child("graphic");
        XNode data = graphic == null ? null : graphic.child("graphicData");
        XNode tbl = data == null ? null : data.child("tbl");
        if (tbl == null) return null;

        SlideNode n = new SlideNode();
        n.kind = SlideNode.TABLE;
        XNode xfrm = node.child("xfrm");
        RectF frame = readFrame(xfrm);
        if (frame == null) return null;
        n.frame = frame;

        SlideNode.TableModel model = new SlideNode.TableModel();
        XNode tblPr = tbl.child("tblPr");
        int firstRow = tblPr == null ? 0 : tblPr.intAttr("firstRow", 0);
        int bandRow = tblPr == null ? 0 : tblPr.intAttr("bandRow", 0);

        XNode grid = tbl.child("tblGrid");
        if (grid != null) {
            for (XNode col : grid.children("gridCol")) {
                model.cols.add(emu(col.attr("w")));
            }
        }

        // 表头/首列的强调色与隔行底色，来自 tblPr 的默认表样式。
        // 没有 tableStyles.xml 的解析能力，这里按 Office 默认「中档样式」近似：
        // 表头用 accent1、隔行用 5% 提亮，保证观感与 PowerPoint 接近。
        int headerFill = theme.color("accent1", 0xFF4472C4);
        int bandFill = PptXml.scaleColor(0xFFFFFFFF, 1f, 0);

        int rowIndex = 0;
        int mergeUp = 0;
        for (XNode tr : tbl.children("tr")) {
            SlideNode.TableRow row = new SlideNode.TableRow();
            row.height = emu(tr.attr("h"));
            for (XNode tc : tr.children("tc")) {
                SlideNode.TableCell cell = new SlideNode.TableCell();
                XNode tcPr = tc.child("tcPr");
                if (tcPr != null) {
                    if (tcPr.attr("marL") != null) cell.insL = emu(tcPr.attr("marL"));
                    if (tcPr.attr("marR") != null) cell.insR = emu(tcPr.attr("marR"));
                    if (tcPr.attr("marT") != null) cell.insT = emu(tcPr.attr("marT"));
                    if (tcPr.attr("marB") != null) cell.insB = emu(tcPr.attr("marB"));
                    String anchor = tcPr.attr("anchor");
                    if ("ctr".equals(anchor)) cell.anchor = 1;
                    else if ("b".equals(anchor)) cell.anchor = 2;
                    else if ("t".equals(anchor)) cell.anchor = 0;
                    cell.spanH = Math.max(1, tcPr.intAttr("gridSpan", 1));
                    String vMerge = tcPr.attr("vMerge");
                    if ("continue".equals(vMerge)) {
                        cell.merged = true;
                        mergeUp++;
                    } else if ("restart".equals(vMerge)) {
                        mergeUp = 0;
                    } else {
                        mergeUp = 0;
                    }
                    XNode fill = tcPr.childOf("solidFill", "noFill");
                    if (fill != null && "solidFill".equals(fill.name)) {
                        cell.fill = colorOf(fill.childOf("schemeClr", "srgbClr"), -1);
                    }
                    cell.borderTop = borderOf(tcPr, "lnT");
                    cell.borderBottom = borderOf(tcPr, "lnB");
                    cell.borderLeft = borderOf(tcPr, "lnL");
                    cell.borderRight = borderOf(tcPr, "lnR");
                    if (tcPr.attr("lnT") == null && tcPr.attr("lnL") == null
                            && tcPr.attr("lnB") == null && tcPr.attr("lnR") == null) {
                        cell.borderWidth = Math.max(0.75f, cell.borderWidth);
                    }
                }
                XNode txBody = tc.child("txBody");
                if (txBody != null) {
                    cell.texts.addAll(readParagraphs(txBody, "lstStyle"));
                }
                row.cells.add(cell);
            }
            if (firstRow == 1 && rowIndex == 0) {
                // 首行表头：只补背景色。文字颜色 XML 里已经写好（白色），
                // 不要在这里二次覆盖——覆盖会绕过 fontColor 的正常解析路径，
                // 让同一段文字出现两种颜色来源。
                for (SlideNode.TableCell c : row.cells) {
                    if (c.fill == -1) c.fill = headerFill;
                }
            } else if (bandRow == 1 && rowIndex % 2 == 0) {
                for (SlideNode.TableCell c : row.cells) {
                    if (c.fill == -1) c.fill = bandFill;
                }
            }
            model.rows.add(row);
            rowIndex++;
        }
        if (model.cols.isEmpty()) {
            int cols = 1;
            for (SlideNode.TableRow r : model.rows) cols = Math.max(cols, r.cells.size());
            float w = frame.width() / cols;
            for (int i = 0; i < cols; i++) model.cols.add(w);
        }
        n.table = model;
        return n;
    }

    /** 单元格某条边的颜色；-1 表示不画。 */
    private int borderOf(XNode tcPr, String name) {
        XNode ln = tcPr.child(name);
        if (ln == null) return -1;
        if (ln.child("noFill") != null) return -1;
        XNode fill = ln.childOf("solidFill");
        if (fill == null) return -1;
        return colorOf(fill.childOf("schemeClr", "srgbClr"), -1);
    }

    private Bitmap loadImage(String path) {
        if (path == null) return null;
        Bitmap cached = images.get(path);
        if (cached != null) return cached;
        byte[] data = zip.get(path);
        if (data == null) return null;
        Bitmap bmp = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            bmp = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable ignored) {
        }
        if (bmp != null) images.put(path, bmp);
        return bmp;
    }

    /* ---------------- 几何 ---------------- */

    private RectF readFrame(XNode xfrm) {
        if (xfrm == null) return null;
        XNode off = xfrm.child("off");
        XNode ext = xfrm.child("ext");
        if (off == null) return null;
        float x = emu(off.attr("x"));
        float y = emu(off.attr("y"));
        float cx = ext == null ? 0f : emu(ext.attr("cx"));
        float cy = ext == null ? 0f : emu(ext.attr("cy"));
        return new RectF(x, y, x + Math.max(0f, cx), y + Math.max(0f, cy));
    }

    private static float emu(String v) {
        if (v == null || v.isEmpty()) return 0f;
        try {
            return Float.parseFloat(v.trim()) / PptXml.EMU_PER_PT;
        } catch (Exception e) {
            return 0f;
        }
    }

    private static float[] xfrmOffset(XNode xfrm) {
        XNode off = xfrm.child("off");
        if (off == null) return new float[]{0f, 0f};
        return new float[]{emu(off.attr("x")), emu(off.attr("y"))};
    }

    private static float[] xfrmExtent(XNode xfrm) {
        XNode ext = xfrm.child("ext");
        if (ext == null) return new float[]{0f, 0f};
        return new float[]{emu(ext.attr("cx")), emu(ext.attr("cy"))};
    }

    private static float[] xfrmChildOffset(XNode xfrm) {
        XNode off = xfrm.child("chOff");
        if (off == null) return new float[]{0f, 0f};
        return new float[]{emu(off.attr("x")), emu(off.attr("y"))};
    }

    private static float[] xfrmChildExtent(XNode xfrm) {
        XNode ext = xfrm.child("chExt");
        if (ext == null) return new float[]{0f, 0f};
        return new float[]{emu(ext.attr("cx")), emu(ext.attr("cy"))};
    }

    private static float rotOf(XNode xfrm) {
        String rot = xfrm.attr("rot");
        if (rot == null || rot.isEmpty()) return 0f;
        try {
            return Float.parseFloat(rot.trim()) / 60000f;
        } catch (Exception e) {
            return 0f;
        }
    }

    private void readGeometry(XNode spPr, SlideNode n) {
        XNode prstGeom = spPr.child("prstGeom");
        if (prstGeom != null) {
            String prst = prstGeom.attr("prst");
            n.prst = prst == null ? "rect" : prst;
            XNode avLst = prstGeom.child("avLst");
            if (avLst != null) {
                for (XNode gd : avLst.children("gd")) {
                    n.adjust.add(formulaValue(gd.attr("fmla")));
                }
            }
            return;
        }
        XNode custGeom = spPr.child("custGeom");
        if (custGeom != null) {
            n.customPath = readCustGeom(custGeom);
        }
    }

    private static float formulaValue(String fmla) {
        if (fmla == null) return 0f;
        String s = fmla.trim();
        if (s.startsWith("val ")) s = s.substring(4).trim();
        try {
            return Float.parseFloat(s) / 100000f;
        } catch (Exception e) {
            return 0f;
        }
    }

    /**
     * 自定义几何。a:path 的坐标是相对 path 的 w/h（未指定时按 1/100 点计），
     * 这里统一归一化到 0..1，绘制时再按形状框缩放。
     */
    private Path readCustGeom(XNode custGeom) {
        XNode pathList = custGeom.child("pathLst");
        if (pathList == null) return null;
        XNode pathNode = pathList.child("path");
        if (pathNode == null) return null;
        float w = pathNode.floatAttr("w", 0f);
        float h = pathNode.floatAttr("h", 0f);
        Path path = new Path();
        for (XNode cmd : pathNode.children) {
            switch (cmd.name) {
                case "moveTo": {
                    float[] p = pointOf(cmd, w, h);
                    if (p != null) path.moveTo(p[0], p[1]);
                    break;
                }
                case "lnTo": {
                    float[] p = pointOf(cmd, w, h);
                    if (p != null) path.lineTo(p[0], p[1]);
                    break;
                }
                case "cubicBezTo": {
                    List<XNode> pts = cmd.children("pt");
                    if (pts.size() >= 3) {
                        float[] a = norm(pts.get(0), w, h);
                        float[] b = norm(pts.get(1), w, h);
                        float[] c = norm(pts.get(2), w, h);
                        path.cubicTo(a[0], a[1], b[0], b[1], c[0], c[1]);
                    }
                    break;
                }
                case "quadBezTo": {
                    List<XNode> pts = cmd.children("pt");
                    if (pts.size() >= 2) {
                        float[] a = norm(pts.get(0), w, h);
                        float[] b = norm(pts.get(1), w, h);
                        path.quadTo(a[0], a[1], b[0], b[1]);
                    }
                    break;
                }
                case "close":
                    path.close();
                    break;
                default:
                    break;
            }
        }
        return path;
    }

    private static float[] pointOf(XNode cmd, float w, float h) {
        XNode pt = cmd.child("pt");
        if (pt == null) return null;
        return norm(pt, w, h);
    }

    private static float[] norm(XNode pt, float w, float h) {
        float x = pt.floatAttr("x", 0f);
        float y = pt.floatAttr("y", 0f);
        float nw = w > 0f ? w : 100f;
        float nh = h > 0f ? h : 100f;
        return new float[]{x / nw, y / nh};
    }

    /* ---------------- 填充 / 线条 ---------------- */

    private void readFill(XNode spPr, SlideNode n) {
        XNode fill = spPr.childOf("solidFill", "gradFill", "noFill", "blipFill", "pattFill");
        if (fill == null) return;
        switch (fill.name) {
            case "solidFill": {
                int c = colorOf(fill.childOf("schemeClr", "srgbClr"), -1);
                n.fillColor = c;
                break;
            }
            case "gradFill": {
                int[] g = gradientOf(fill);
                if (g != null) {
                    n.gradStart = g[0];
                    n.gradEnd = g[1];
                    n.gradAngle = g[2];
                }
                break;
            }
            default:
                n.fillColor = -1;
                break;
        }
    }

    private void readLine(XNode ln, SlideNode n) {
        if (ln == null) return;
        String w = ln.attr("w");
        if (w != null) {
            try {
                n.lineWidth = Float.parseFloat(w.trim()) / PptXml.EMU_PER_PT;
            } catch (Exception ignored) {
            }
        }
        XNode dash = ln.child("prstDash");
        if (dash != null) n.lineDash = PptXml.dashOf(dash.attr("val"));
        XNode noFill = ln.child("noFill");
        if (noFill != null) {
            n.lineColor = -1;
            return;
        }
        XNode fill = ln.childOf("solidFill", "gradFill");
        if (fill == null) return;
        if ("solidFill".equals(fill.name)) {
            n.lineColor = colorOf(fill.childOf("schemeClr", "srgbClr"), -1);
        } else {
            int[] g = gradientOf(fill);
            if (g != null) n.lineColor = g[0];
        }
    }

    /** 解析颜色节点，顺带应用 lumMod/lumOff/shade/tint/alpha。 */
    private int colorOf(XNode color, int def) {
        if (color == null) return def;
        int base;
        if ("srgbClr".equals(color.name)) {
            base = PptXml.rgb(color.attr("val"));
        } else if ("schemeClr".equals(color.name)) {
            base = theme.color(color.attr("val"), def);
        } else if ("prstClr".equals(color.name)) {
            base = presetColor(color.attr("val"));
        } else {
            return def;
        }
        if (base == -1) return def;

        XNode lumMod = color.child("lumMod");
        XNode lumOff = color.child("lumOff");
        XNode shade = color.child("shade");
        XNode tint = color.child("tint");
        float factor = 1f;
        int add = 0;
        if (shade != null) factor *= shade.floatAttr("val", 100000f) / 100000f;
        if (tint != null) add += Math.round(255f * (1f - tint.floatAttr("val", 100000f) / 100000f));
        if (lumMod != null) factor *= lumMod.floatAttr("val", 100000f) / 100000f;
        if (lumOff != null) add += Math.round(255f * lumOff.floatAttr("val", 100000f) / 100000f);
        if (factor == 1f && add == 0) return base;
        return PptXml.scaleColor(base, factor, add);
    }

    private static int presetColor(String name) {
        if (name == null) return -1;
        switch (name) {
            case "black": return 0xFF000000;
            case "white": return 0xFFFFFFFF;
            case "red": return 0xFFFF0000;
            case "green": return 0xFF008000;
            case "blue": return 0xFF0000FF;
            case "yellow": return 0xFFFFFF00;
            case "gray":
            case "grey": return 0xFF808080;
            case "dkGray": return 0xFFA9A9A9;
            default: return -1;
        }
    }

    /** 渐变：返回 [起始色, 结束色, 角度]。 */
    private int[] gradientOf(XNode fill) {
        List<Integer> stops = new ArrayList<>();
        XNode gsLst = fill.child("gsLst");
        if (gsLst != null) {
            for (XNode gs : gsLst.children("gs")) {
                int c = colorOf(gs.childOf("schemeClr", "srgbClr"), -1);
                if (c != -1) stops.add(c);
            }
        }
        if (stops.isEmpty()) return null;
        float angle = 0f;
        XNode lin = fill.child("lin");
        if (lin != null) {
            angle = lin.floatAttr("ang", 0f);
        } else {
            XNode path = fill.child("path");
            if (path != null) {
                // 射线/路径渐变：用 45° 近似
                angle = 2700000f;
            }
        }
        return new int[]{stops.get(0), stops.get(stops.size() - 1), (int) angle};
    }

    /* ---------------- bodyPr / 文本 ---------------- */

    private void readBodyPr(XNode bodyPr, SlideNode n) {
        if (bodyPr == null) return;
        if (bodyPr.attr("lIns") != null) n.insL = emu(bodyPr.attr("lIns"));
        if (bodyPr.attr("tIns") != null) n.insT = emu(bodyPr.attr("tIns"));
        if (bodyPr.attr("rIns") != null) n.insR = emu(bodyPr.attr("rIns"));
        if (bodyPr.attr("bIns") != null) n.insB = emu(bodyPr.attr("bIns"));
        String anchor = bodyPr.attr("anchor");
        if (anchor != null) {
            switch (anchor) {
                case "ctr":
                    n.anchor = 1;
                    break;
                case "b":
                    n.anchor = 2;
                    break;
                default:
                    n.anchor = 0;
                    break;
            }
        }
        XNode wrap = bodyPr.child("wrap");
        String wrapVal = wrap == null ? bodyPr.attr("wrap") : wrap.attr("val");
        if ("none".equals(wrapVal)) n.wrap = false;
    }
    /**
     * 读 txBody 里的段落。
     *
     * @param lstStyleName 该 body 里用于兜底样式的位置（通常 txBody/a:lstStyle）
     */
    private List<SlideNode.TextBlock> readParagraphs(XNode txBody, String lstStyleName) {
        List<SlideNode.TextBlock> blocks = new ArrayList<>();
        if (txBody == null) return blocks;
        XNode lstStyle = txBody.child(lstStyleName);
        for (XNode p : txBody.children("p")) {
            SlideNode.TextBlock tb = new SlideNode.TextBlock();
            XNode pPr = p.child("pPr");
            if (pPr != null) readParaProps(pPr, tb);
            if (lstStyle != null) applyLevelDefaults(tb, lstStyle);

            // run：a:r 与 a:fld（页码等字段）都按 run 处理
            for (XNode child : p.children) {
                if ("r".equals(child.name) || "fld".equals(child.name)) {
                    SlideNode.Span span = new SlideNode.Span();
                    XNode rPr = child.child("rPr");
                    if (rPr != null) readRunProps(rPr, span);
                    XNode t = child.child("t");
                    span.text = t == null ? "" : t.text();
                    tb.spans.add(span);
                } else if ("br".equals(child.name)) {
                    SlideNode.Span br = new SlideNode.Span();
                    br.text = "\n";
                    br.size = tb.defSize;
                    tb.spans.add(br);
                }
            }
            // 空段（只有 endParaRPr）也要占一行
            XNode end = p.child("endParaRPr");
            if (end != null) {
                if (end.attr("sz") != null) tb.defSize = PptXml.hundredthsToPt(end.attr("sz"), tb.defSize);
                if (end.boolAttr("b", false)) tb.defBold = true;
                int c = colorOf(end.childOf("schemeClr", "srgbClr"), -1);
                if (c != -1) tb.defColor = c;
                String f = end.childOf("latin", "ea") == null ? null
                        : end.childOf("latin", "ea").attr("typeface");
                if (f != null && !f.isEmpty()) tb.defFont = f;
            }
            // 段落默认值兜底到所有 run
            for (SlideNode.Span s : tb.spans) {
                if (s.size <= 0f) s.size = tb.defSize;
                if (s.color == 0xFF000000 && tb.defColor != 0xFF000000) s.color = tb.defColor;
            }
            blocks.add(tb);
        }
        return blocks;
    }

    private void readParaProps(XNode pPr, SlideNode.TextBlock tb) {
        String algn = pPr.attr("algn");
        if (algn != null) tb.align = alignOf(algn);
        tb.level = pPr.intAttr("lvl", 0);
        // marL = 段落左缩进（正文起点相对文本框内沿），indent = 首行相对 marL 的偏移，
        // 负数即悬挂缩进（项目符号在悬挂区里）。两者是独立属性，不能相互替代。
        String marL = pPr.attr("marL");
        if (marL != null) tb.indent = emu(marL);
        String indent = pPr.attr("indent");
        if (indent != null) {
            float v = emu(indent);
            if (v < 0f) {
                tb.hanging = -v;
                // 只写了负 indent、没写 marL 时，PowerPoint 把 marL 也置为 |indent|：
                // 项目符号落在文本框内沿，正文从 |indent| 处开始。
                // 实测 mixed 样本：indent=−22.5pt，正文 x=56+7.2+22.5≈85.8，与此一致。
                if (marL == null && tb.indent == 0f) tb.indent = -v;
            }
        }

        XNode lnSpc = pPr.child("lnSpc");
        if (lnSpc != null) {
            XNode pct = lnSpc.child("spcPct");
            XNode pts = lnSpc.child("spcPts");
            if (pct != null) tb.lineMult = pct.floatAttr("val", 100000f) / 100000f;
            else if (pts != null) tb.lineExact = pts.floatAttr("val", 100000f) / 100f;
        }
        XNode spcBef = pPr.child("spcBef");
        if (spcBef != null) {
            XNode pts = spcBef.child("spcPts");
            if (pts != null) tb.spaceBefore = pts.floatAttr("val", 0f) / 100f;
        }
        XNode spcAft = pPr.child("spcAft");
        if (spcAft != null) {
            XNode pts = spcAft.child("spcPts");
            if (pts != null) tb.spaceAfter = pts.floatAttr("val", 0f) / 100f;
        }
        XNode buChar = pPr.child("buChar");
        if (buChar != null) tb.bulletChar = buChar.attr("char");
        XNode buAutoNum = pPr.child("buAutoNum");
        if (buAutoNum != null) {
            tb.autoNum = buAutoNum.attr("type");
            tb.autoNumStart = buAutoNum.intAttr("startAt", 1);
        }
        if (pPr.child("buNone") != null) {
            tb.bulletChar = null;
            tb.autoNum = null;
        }
        XNode buClr = pPr.child("buClr");
        if (buClr != null) {
            int c = colorOf(buClr.childOf("schemeClr", "srgbClr"), -1);
            if (c != -1) tb.bulletColor = c;
        }
        // 段内 defRPr（pPr/a:defRPr）是段落默认字符样式
        XNode defRPr = pPr.child("defRPr");
        if (defRPr != null) {
            String sz = defRPr.attr("sz");
            if (sz != null) tb.defSize = PptXml.hundredthsToPt(sz, tb.defSize);
            if (defRPr.boolAttr("b", false)) tb.defBold = true;
            int c = colorOf(defRPr.childOf("schemeClr", "srgbClr"), -1);
            if (c != -1) tb.defColor = c;
            XNode font = defRPr.childOf("latin", "ea");
            if (font != null) {
                String f = font.attr("typeface");
                if (f != null && !f.isEmpty()) tb.defFont = f;
            }
        }
    }

    /** lstStyle 里对应级别的 lvlNpPr 作为兜底。 */
    /** 各级大纲的默认左缩进（pt）：PowerPoint 每级递增 0.5in = 36pt。 */
    private static final float[] LEVEL_INDENT = {0f, 36f, 72f, 108f, 144f, 180f, 216f, 252f, 288f};

    /**
     * 各级大纲的额外左缩进（pt）。
     *
     * <p>PowerPoint 的规则：项目符号段落如果只写了 lvl 没有 marL，
     * 正文起点 = 基础 marL + 级别 × 0.5in。实测 bullets 样本：
     * 文本框 x=60、lIns=7.2，一级正文 x=89.8（= 67.2 + 22.5）、
     * 二级 x=103.2（再 +13.5）、三级 x=139.2（再 +49.5）。
     * 增量不是整整 36pt，是因为悬挂缩进只为一级占用了一次。
     */
    private static final float[] LEVEL_EXTRA = {0f, 13.5f, 49.5f, 85.5f, 121.5f, 157.5f, 193.5f, 229.5f, 265.5f};

    private void applyLevelDefaults(SlideNode.TextBlock tb, XNode lstStyle) {
        // 只对「有项目符号 + 级别 > 0」的段落补额外缩进：
        // 普通正文（无符号）即使写了 lvl 也不应该缩进。
        boolean hasBullet = tb.bulletChar != null || tb.autoNum != null;
        if (hasBullet && tb.level > 0 && tb.level < LEVEL_EXTRA.length) {
            tb.indent += LEVEL_EXTRA[tb.level];
        }
        XNode lvl = lstStyle == null ? null
                : lstStyle.child("lvl" + (tb.level + 1) + "pPr");
        if (lvl == null && lstStyle != null) lvl = lstStyle.child("lvl1pPr");
        if (lvl == null) return;
        if (tb.align == 0) {
            String algn = lvl.attr("algn");
            if (algn != null) tb.align = alignOf(algn);
        }
        if (tb.indent == 0f) {
            String marL = lvl.attr("marL");
            if (marL != null) tb.indent = emu(marL);
        }
        if (tb.hanging == 0f) {
            String indent = lvl.attr("indent");
            if (indent != null) {
                float v = emu(indent);
                if (v < 0) tb.hanging = -v;
            }
        }
        if (tb.bulletChar == null && tb.autoNum == null) {
            XNode buChar = lvl.child("buChar");
            XNode buAutoNum = lvl.child("buAutoNum");
            if (buChar != null) tb.bulletChar = buChar.attr("char");
            else if (buAutoNum != null) tb.autoNum = buAutoNum.attr("type");
            if (lvl.child("buNone") != null) {
                tb.bulletChar = null;
                tb.autoNum = null;
            }
        }
        XNode defRPr = lvl.child("defRPr");
        if (defRPr != null) {
            if (defRPr.attr("sz") != null) {
                tb.defSize = PptXml.hundredthsToPt(defRPr.attr("sz"), tb.defSize);
            }
            if (defRPr.boolAttr("b", false)) tb.defBold = true;
            int c = colorOf(defRPr.childOf("schemeClr", "srgbClr"), -1);
            if (c != -1) tb.defColor = c;
            XNode font = defRPr.childOf("latin", "ea");
            if (font != null) {
                String f = font.attr("typeface");
                if (f != null && !f.isEmpty()) tb.defFont = f;
            }
        }
    }

    private void readRunProps(XNode rPr, SlideNode.Span span) {
        if (rPr.attr("sz") != null) span.size = PptXml.hundredthsToPt(rPr.attr("sz"), span.size);
        if (rPr.boolAttr("b", false)) span.bold = true;
        if (rPr.boolAttr("i", false)) span.italic = true;
        String u = rPr.attr("u");
        if (u != null && !"none".equals(u)) span.underline = true;
        if (rPr.boolAttr("strike", false)) span.strike = true;
        int baseline = rPr.intAttr("baseline", 0);
        if (baseline > 0) span.vertAlign = 1;
        else if (baseline < 0) span.vertAlign = 2;
        int c = colorOf(rPr.childOf("schemeClr", "srgbClr"), -1);
        if (c != -1) span.color = c;
        XNode font = rPr.childOf("latin", "ea");
        if (font != null) {
            String f = font.attr("typeface");
            if (f != null && !f.isEmpty()) span.font = f;
        }
    }

    static int alignOf(String algn) {
        if (algn == null) return 0;
        switch (algn) {
            case "ctr":
                return 1;
            case "r":
                return 2;
            case "just":
            case "dist":
                return 3;
            default:
                return 0;
        }
    }

    /* ---------------- 占位符继承 ---------------- */

    private void applyPlaceholderDefaults(List<SlideNode.TextBlock> blocks, String phType) {
        List<SlideNode.TextBlock> src = layoutSamples.get(phType);
        if (src == null) src = masterSamples.get(phType);
        if (src == null) return;
        for (int i = 0; i < blocks.size(); i++) {
            SlideNode.TextBlock dst = blocks.get(i);
            SlideNode.TextBlock def = src.get(Math.min(i, src.size() - 1));
            if (dst.spans.isEmpty()) {
                dst.defSize = def.defSize;
                dst.defFont = def.defFont;
                dst.defColor = def.defColor;
                dst.defBold = def.defBold;
            }
            if (dst.bulletChar == null && dst.autoNum == null) {
                dst.bulletChar = def.bulletChar;
                dst.autoNum = def.autoNum;
                if (dst.bulletColor == -1) dst.bulletColor = def.bulletColor;
            }
            if (dst.lineMult == 1f && dst.lineExact <= 0f) dst.lineMult = def.lineMult;
            if (dst.align == 0) dst.align = def.align;
            // 缩进不能从版式继承：版式里的占位符只有示意文本，marL 与我们实际段落
            // 的级别缩进不是一回事。实测覆盖后一级项目会左移 11.5pt。
        }
    }

    /** 读版式/母版里的占位符样式与位置。 */
    private void readSamples(String partPath, Map<String, List<SlideNode.TextBlock>> samples,
                            Map<String, RectF> frames) {
        XNode root = XNode.parse(zip.get(partPath));
        if (root == null) return;
        XNode tree = root.find("spTree");
        if (tree == null) return;
        for (XNode sp : tree.children("sp")) {
            XNode nvSpPr = sp.child("nvSpPr");
            XNode ph = nvSpPr == null ? null : nvSpPr.find("ph");
            if (ph == null) continue;
            String type = ph.attr("type");
            if (type == null) type = "body";
            XNode spPr = sp.child("spPr");
            RectF f = spPr == null ? null : readFrame(spPr.child("xfrm"));
            if (f != null && !frames.containsKey(type)) frames.put(type, f);
            XNode txBody = sp.child("txBody");
            if (txBody == null) continue;
            List<SlideNode.TextBlock> blocks = readParagraphs(txBody, "lstStyle");
            if (!blocks.isEmpty() && !samples.containsKey(type)) samples.put(type, blocks);
        }
    }

    /* ---------------- 字体解析 ---------------- */

    void resolveFonts(Slide slide) {
        for (SlideNode n : slide.nodes) resolveFonts(n);
    }

    private void resolveFonts(SlideNode n) {
        for (SlideNode.TextBlock tb : n.texts) resolveFonts(tb);
        // 表格单元格里的段落也要解析字体：漏掉这一步会让 span.typeface 为 null，
        // Android 只能回退成 Type3 位图字体（实测整张表格的中文都变成单个 Type3 对象）。
        if (n.table != null) {
            for (SlideNode.TableRow row : n.table.rows) {
                for (SlideNode.TableCell cell : row.cells) {
                    for (SlideNode.TextBlock tb : cell.texts) resolveFonts(tb);
                }
            }
        }
        for (SlideNode c : n.children) resolveFonts(c);
    }

    private void resolveFonts(SlideNode.TextBlock tb) {
        for (SlideNode.Span s : tb.spans) {
            String font = s.font;
            if (font == null || font.isEmpty() || font.startsWith("+")) {
                font = expandThemeFont(font, tb.defFont);
            }
            s.font = font;
            // 粗体一律走「合成粗体」而不是单独的粗体字体文件：
            // Android 的 PdfDocument 不做字体子集化，一个 PDF 里嵌两套雅黑
            // 就是 6.3MB（实测），只嵌一套 + 合成粗体是 3.8MB，打印观感几乎无差别。
            boolean bold = s.bold || tb.defBold;
            s.typeface = fonts.resolve(font, false);
            s.bold = bold;
        }
    }

    private String expandThemeFont(String font, String fallback) {
        if (font == null || !font.startsWith("+")) {
            if (font != null && !font.isEmpty()) return font;
            if (fallback != null && !fallback.isEmpty() && !fallback.startsWith("+")) return fallback;
            return theme.minorEa != null ? theme.minorEa : "宋体";
        }
        if (font.contains("mj")) {
            if (theme.majorEa != null) return theme.majorEa;
            if (theme.majorLatin != null) return theme.majorLatin;
            return "宋体";
        }
        if (theme.minorEa != null) return theme.minorEa;
        if (theme.minorLatin != null) return theme.minorLatin;
        return "宋体";
    }
}
