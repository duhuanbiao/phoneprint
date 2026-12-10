package com.phoneprint.app.core.docx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.Xml;

import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.font.FontLibrary;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * DOCX 渲染：样式继承 + 段落属性 + 编号 + 表格（含合并） + 内联图片。
 *
 * 目标是"结构完整、版式接近"：常见公文/合同/报告能还原到可直接打印的程度；
 * 页眉页脚、文本框、艺术字、图文环绕暂不支持。
 */
public final class DocxDoc extends PrintDoc {

    /* ---------------- 模型 ---------------- */

    static final class Run {
        String text = "";
        boolean bold, italic, underline, strike;
        boolean caps, smallCaps;
        int color = -1;
        float size;            // 磅
        String font;
        int vertAlign;         // 0 正常 1 上标 2 下标
        Bitmap image;          // 内联图片
        float imgW, imgH;
    }

    static final class Para {
        final List<Run> runs = new ArrayList<>();
        int align = 0;          // 0 左 1 中 2 右 3 两端
        float indentLeft, indentRight, firstLine;
        // 字符单位缩进（中文 Word 常用），>0 时优先于 twips 值
        float indentLeftChars = -1f, firstLineChars = -2f;
        float spaceBefore, spaceAfter;
        int lineRaw;            // w:line 原值：auto 时 240 = 单倍，exact 时是 twips
        int lineRule;           // 0 auto 1 exact 2 atLeast
        boolean lineExplicit;   // 文档是否真的写了行距（区分我们自己的兜底默认值）
        boolean pageBreakBefore;
        float styleSize;
        boolean styleBold;
        boolean styleItalic;
        int styleColor = -1;
        String styleFont;
        String numId;
        int numLevel;
        String label;
        /**
         * Word 的「单行行高」（pt）。每行（含段落最后一行）都占满这个高度。
         * Android 的 StaticLayout 不会在最后一行之后补行距，若直接用
         * getLineBottom−getLineTop 当段落高度，单行段落就会只有字体高度，
         * 表现为段与段紧贴在一起。排版时一律按 行数 × lineHeight 计高。
         */
        float lineHeight;
        /**
         * 字形在行框内需要下移的量（pt）。Word 让字形在行框内垂直居中，
         * StaticLayout 则贴顶，二者相差半个行距余量。
         */
        float baselineShift;
        /** 段落左缩进（pt），绘制时作为横坐标偏移。 */
        float indentOffset;
    }

    static final class Border {
        int style;          // 0 无 1 单线 2 双线 3 虚线 4 点线
        float width = 0.5f;
        int color = 0xFF000000;
    }

    static final class Borders {
        Border top, left, bottom, right, insideH, insideV;
    }

    static final class Cell {
        Borders borders;
        int gridSpan = 1;
        int vMerge;             // 0 无 1 起始 2 继续
        final List<Para> paras = new ArrayList<>();
        float width;
        float height;
    }

    static final class Row {
        final List<Cell> cells = new ArrayList<>();
        float height;
        boolean header;
    }

    static final class Table {
        Borders borders;
        final List<Float> grid = new ArrayList<>();
        final List<Row> rows = new ArrayList<>();
        float width;
        int headerRows;
    }

    interface Block {
    }

    static final class ParaBlock implements Block {
        final Para para;

        ParaBlock(Para p) {
            this.para = p;
        }
    }

    static final class TableBlock implements Block {
        final Table table;

        TableBlock(Table t) {
            this.table = t;
        }
    }

    static final class Style {
        String id;
        String basedOn;
        boolean isDefault;
        // 段落属性
        Integer align;
        Float indentLeft, indentRight, firstLine;
        Float spaceBefore, spaceAfter;
        Integer lineRaw;
        Integer lineRule;
        // 字符属性
        Boolean bold, italic, underline, strike;
        Float size;
        Integer color;
        String font;
        Integer vertAlign;
    }

    /* ---------------- 状态 ---------------- */

    private final String docTitle;
    private final List<Block> blocks = new ArrayList<>();
    private final Map<String, byte[]> zip = new LinkedHashMap<>();
    private final Map<String, String> rels = new HashMap<>();
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<String, String> abstractOfNum = new HashMap<>();
    private final Map<String, Numbering.Level[]> levelsOfAbstract = new HashMap<>();
    private final Map<String, int[]> counters = new HashMap<>();
    private final Map<String, Bitmap> imageCache = new HashMap<>();

    private String headerRelId;
    private String footerRelId;
    private final List<Para> headerParas = new ArrayList<>();
    private final List<Para> footerParas = new ArrayList<>();
    private boolean footerNeedsPageNo;
    private boolean footerNeedsTotal;

    private float pageW = 595f;
    private float pageH = 842f;
    private float marginL = 72f, marginR = 72f, marginT = 72f, marginB = 72f;

    private final List<Laid> pages = new ArrayList<>();
    private float layoutWidth;
    private float layoutHeight;
    private float lastLayoutWidth = -1f;
    /** docx 整页尺寸（未减页边距），用于保留 Word 的页边距比例 */
    private float fullPageW;
    private float fullPageH;
    // w:docGrid 的 linePitch（pt）。>0 表示文档启用了行网格，正文行距按它取整。
    private float gridPitch = 0f;
    /** 主题里的中文正文字体名 */
    private String themeEastAsiaFont;
    /** 内置字体库（按文档声明的字体名精确取字体） */
    private final FontLibrary fonts;

    private DocxDoc(Context context, String title) {
        this.docTitle = title;
        this.fonts = FontLibrary.get(context);
    }

    /* ---------------- 解析入口 ---------------- */

    public static DocxDoc parse(Context context, Uri uri, String name) throws IOException {
        DocxDoc doc = new DocxDoc(context, name == null ? "Word 文档" : name);
        doc.read(context, uri);
        doc.parseTheme();
        doc.parseStyles();
        doc.parseNumbering();
        doc.parseRels();
        doc.parseBody();
        doc.resolveNumbers();
        doc.applySection();
        doc.loadHeaderFooter();
        return doc;
    }

    private void read(Context context, Uri uri) throws IOException {
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法打开文件");
            ZipInputStream zis = new ZipInputStream(raw);
            ZipEntry entry;
            byte[] buf = new byte[16384];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String entryName = entry.getName();
                boolean wanted = entryName.equals("word/document.xml")
                        || entryName.equals("word/styles.xml")
                        || entryName.equals("word/numbering.xml")
                        || entryName.equals("word/_rels/document.xml.rels")
                        || entryName.equals("word/theme/theme1.xml")
                        || entryName.equals("word/settings.xml")
                        || entryName.startsWith("word/media/")
                        || entryName.startsWith("word/header")
                        || entryName.startsWith("word/footer")
                        || entryName.equals("[Content_Types].xml");
                if (!wanted) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                zip.put(entryName, out.toByteArray());
            }
        }
        if (!zip.containsKey("word/document.xml")) throw new IOException("不是有效的 Word 文档");
    }

    /* ---------------- 样式 ---------------- */

    private void parseStyles() {
        byte[] data = zip.get("word/styles.xml");
        if (data == null) return;
        try {
            XmlPullParser p = newParser(data);
            Style current = null;
            boolean inDocDefaults = false;
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = local(p.getName());
                    if ("docDefaults".equals(tag)) {
                        inDocDefaults = true;
                    } else if ("style".equals(tag)) {
                        current = new Style();
                        current.id = attr(p, "styleId");
                        current.isDefault = "1".equals(attr(p, "default"));
                        String type = attr(p, "type");
                        if (!"paragraph".equals(type) && !"character".equals(type)) current = null;
                        else styles.put(current.id, current);
                    } else if (current != null) {
                        readStyleTag(p, tag, current);
                    } else if (inDocDefaults) {
                        readDocDefaults(p, tag);
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String tag = local(p.getName());
                    if ("style".equals(tag)) current = null;
                    else if ("docDefaults".equals(tag)) inDocDefaults = false;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readDocDefaults(XmlPullParser p, String tag) {
        // docDefaults 的 rPr/pPr 作为全局兜底
        if ("sz".equals(tag)) defaultSize = halfPoints(p);
        else if ("b".equals(tag)) defaultBold = !"0".equals(attr(p, "val"));
        else if ("jc".equals(tag)) defaultAlign = alignOf(attr(p, "val"));
        else if ("spacing".equals(tag)) {
            defaultSpacingAfter = twips(p, "after");
            int lr = parseInt(attr(p, "line"), 0);
            if (lr > 0) {
                defaultLine = lr;
                defaultLineExplicit = true;
            }
        } else if ("ind".equals(tag)) {
            defaultIndentLeft = twips(p, "left") > 0 ? twips(p, "left") : twips(p, "start");
        }
    }

    private float defaultSize = 10.5f;
    private boolean defaultBold = false;
    private int defaultAlign = 0;
    // 严格按 OOXML：文档没声明段后距就是 0，不要替用户补 Word 模板的 8pt，
    // 否则每段下方多出 8pt，整页高度会被撑长、分页位置与原文档不符。
    private float defaultSpacingAfter = 0f;
    private float defaultIndentLeft = 0f;
    // 同上：未声明行距按单倍（lineRaw=240 auto），由 buildLayout 决定是否套文档网格。
    private int defaultLine = 240;
    private boolean defaultLineExplicit = false;

    private void readStyleTag(XmlPullParser p, String tag, Style s) {
        switch (tag) {
            case "basedOn":
                s.basedOn = attr(p, "val");
                break;
            case "jc":
                s.align = alignOf(attr(p, "val"));
                break;
            case "ind":
                s.indentLeft = twips(p, "left") > 0 ? twips(p, "left") : twips(p, "start");
                s.indentRight = twips(p, "right") > 0 ? twips(p, "right") : twips(p, "end");
                s.firstLine = twips(p, "firstLine") > 0 ? twips(p, "firstLine") : -twips(p, "hanging");
                break;
            case "spacing":
                s.spaceBefore = twips(p, "before");
                s.spaceAfter = twips(p, "after");
                s.lineRaw = parseInt(attr(p, "line"), 0);
                s.lineRule = lineRule(attr(p, "lineRule"));
                break;
            case "b":
                s.bold = !"0".equals(attr(p, "val"));
                break;
            case "i":
                s.italic = !"0".equals(attr(p, "val"));
                break;
            case "u":
                s.underline = !"none".equals(attr(p, "val"));
                break;
            case "strike":
                s.strike = true;
                break;
            case "sz":
                s.size = halfPoints(p);
                break;
            case "color":
                s.color = colorOf(attr(p, "val"));
                break;
            case "rFonts":
                s.font = fontOf(p);
                break;
            case "vertAlign":
                s.vertAlign = vertAlignOf(attr(p, "val"));
                break;
            default:
                break;
        }
    }

    private Style resolveStyle(String id) {
        if (id == null || id.isEmpty()) return null;
        Style s = styles.get(id);
        if (s == null) return null;
        if (s.basedOn != null && !s.basedOn.isEmpty() && !s.basedOn.equals(id)) {
            Style base = resolveStyle(s.basedOn);
            if (base != null) {
                if (s.align == null) s.align = base.align;
                if (s.indentLeft == null) s.indentLeft = base.indentLeft;
                if (s.indentRight == null) s.indentRight = base.indentRight;
                if (s.firstLine == null) s.firstLine = base.firstLine;
                if (s.spaceBefore == null) s.spaceBefore = base.spaceBefore;
                if (s.spaceAfter == null) s.spaceAfter = base.spaceAfter;
                if (s.lineRaw == null) s.lineRaw = base.lineRaw;
                if (s.lineRule == null) s.lineRule = base.lineRule;
                if (s.bold == null) s.bold = base.bold;
                if (s.italic == null) s.italic = base.italic;
                if (s.underline == null) s.underline = base.underline;
                if (s.strike == null) s.strike = base.strike;
                if (s.size == null) s.size = base.size;
                if (s.color == null) s.color = base.color;
                if (s.font == null) s.font = base.font;
                if (s.vertAlign == null) s.vertAlign = base.vertAlign;
            }
        }
        return s;
    }

    /* ---------------- 编号 ---------------- */

    static final class Numbering {
        static final class Level {
            String fmt = "decimal";
            String text = "";
            int start = 1;
            float indent = 0f;
            float hanging = 0f;
        }
    }

    private void parseNumbering() {
        byte[] data = zip.get("word/numbering.xml");
        if (data == null) return;
        try {
            XmlPullParser p = newParser(data);
            String abstractId = null;
            String currentNum = null;
            Numbering.Level[] levels = null;
            Numbering.Level level = null;
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = local(p.getName());
                    if ("abstractNum".equals(tag)) {
                        abstractId = attr(p, "abstractNumId");
                        levels = new Numbering.Level[9];
                        for (int i = 0; i < 9; i++) levels[i] = new Numbering.Level();
                    } else if ("num".equals(tag)) {
                        currentNum = attr(p, "numId");
                    } else if ("abstractNumId".equals(tag) && currentNum != null) {
                        abstractOfNum.put(currentNum, attr(p, "val"));
                    } else if ("lvl".equals(tag) && levels != null) {
                        int ilvl = parseInt(attr(p, "ilvl"), 0);
                        if (ilvl >= 0 && ilvl < 9) level = levels[ilvl];
                    } else if (level != null) {
                        if ("numFmt".equals(tag)) level.fmt = attr(p, "val");
                        else if ("lvlText".equals(tag)) level.text = attr(p, "val");
                        else if ("start".equals(tag)) level.start = parseInt(attr(p, "val"), 1);
                        else if ("ind".equals(tag)) {
                            level.indent = twips(p, "left") > 0 ? twips(p, "left") : twips(p, "start");
                            level.hanging = twips(p, "hanging");
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String tag = local(p.getName());
                    if ("lvl".equals(tag)) level = null;
                    else if ("abstractNum".equals(tag)) {
                        if (abstractId != null && levels != null) levelsOfAbstract.put(abstractId, levels);
                        abstractId = null;
                    } else if ("num".equals(tag)) currentNum = null;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private String numberLabel(Para para) {
        if (para.numId == null || "0".equals(para.numId)) return null;
        String abstractId = abstractOfNum.get(para.numId);
        Numbering.Level[] levels = abstractId == null ? null : levelsOfAbstract.get(abstractId);
        if (levels == null) return null;
        int[] counter = counters.get(para.numId);
        if (counter == null) {
            counter = new int[9];
            for (int i = 0; i < 9; i++) counter[i] = levels[i].start;
            counters.put(para.numId, counter);
        }
        int lvl = Math.max(0, Math.min(8, para.numLevel));
        if (levels[lvl].indent > 0) para.indentLeft = levels[lvl].indent;
        if (levels[lvl].hanging > 0) para.firstLine = -levels[lvl].hanging;
        if (counter[lvl] == 0) counter[lvl] = levels[lvl].start;
        String text = levels[lvl].text == null ? "" : levels[lvl].text;
        if ("bullet".equals(levels[lvl].fmt)) {
            if (text.isEmpty() || text.length() <= 2) text = "•";
        } else {
            for (int i = 0; i <= lvl && i < 9; i++) {
                String token = "%" + (i + 1);
                if (text.contains(token)) {
                    text = text.replace(token, formatNumber(levels[i].fmt, counter[i]));
                }
            }
        }
        counter[lvl]++;
        for (int i = lvl + 1; i < 9; i++) counter[i] = levels[i].start;
        return text;
    }

    private static String formatNumber(String fmt, int n) {
        if ("lowerLetter".equals(fmt)) return String.valueOf((char) ('a' + Math.max(0, n - 1) % 26));
        if ("upperLetter".equals(fmt)) return String.valueOf((char) ('A' + Math.max(0, n - 1) % 26));
        if ("lowerRoman".equals(fmt)) return roman(n).toLowerCase();
        if ("upperRoman".equals(fmt)) return roman(n);
        return String.valueOf(n);
    }

    private static String roman(int n) {
        if (n <= 0 || n > 50) return String.valueOf(n);
        String[] sym = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        int[] val = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < val.length; i++) {
            while (n >= val[i]) {
                sb.append(sym[i]);
                n -= val[i];
            }
        }
        return sb.toString();
    }

    /* ---------------- 关系与图片 ---------------- */

    private void parseRels() {
        byte[] data = zip.get("word/_rels/document.xml.rels");
        if (data == null) return;
        try {
            XmlPullParser p = newParser(data);
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && "Relationship".equals(p.getName())) {
                    String id = attr(p, "Id");
                    String target = attr(p, "Target");
                    if (id != null && target != null) rels.put(id, target);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private Bitmap image(String relId, float wPt, float hPt) {
        String target = rels.get(relId);
        if (target == null) return null;
        String path = target.startsWith("/") ? target.substring(1) : "word/" + target;
        Bitmap cached = imageCache.get(path);
        if (cached != null) return cached;
        byte[] data = zip.get(path);
        if (data == null) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        int targetPx = (int) Math.max(64, Math.min(1600, wPt));
        int sample = 1;
        while (options.outWidth / (sample * 2) >= targetPx && sample < 8) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (bmp != null) imageCache.put(path, bmp);
        return bmp;
    }

    /* ---------------- 正文 ---------------- */

    private void parseBody() {
        byte[] data = zip.get("word/document.xml");
        try {
            XmlPullParser p = newParser(data);
            List<Block> target = blocks;
            List<List<Block>> stack = new ArrayList<>();
            Para currentPara = null;
            Run currentRun = null;
            Table currentTable = null;
            Row currentRow = null;
            Cell currentCell = null;
            List<Para> cellParas = null;
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = local(p.getName());
                    if ("p".equals(tag)) {
                        currentPara = newPara();
                        currentRun = null;
                    } else if ("tbl".equals(tag)) {
                        currentTable = newTable();
                    } else if ("tblPr".equals(tag) && currentTable != null) {
                        readTableProps(p, currentTable);
                        stack.add(target);
                        target = new ArrayList<>();
                    } else if ("tr".equals(tag) && currentTable != null) {
                        currentRow = new Row();
                        currentTable.rows.add(currentRow);
                    } else if ("tc".equals(tag) && currentRow != null) {
                        currentCell = new Cell();
                        currentRow.cells.add(currentCell);
                        cellParas = currentCell.paras;
                    } else if ("tcPr".equals(tag) && currentCell != null) {
                        readCellProps(p, currentCell);
                    } else if ("trPr".equals(tag) && currentRow != null) {
                        readRowProps(p, currentRow);
                    } else if ("gridCol".equals(tag) && currentTable != null) {
                        currentTable.grid.add(twips(p, "w"));
                    } else if ("pPr".equals(tag) && currentPara != null) {
                        readParaProps(p, currentPara);
                    } else if ("r".equals(tag) && currentPara != null) {
                        currentRun = newRun(currentPara);
                    } else if ("rPr".equals(tag) && currentRun != null) {
                        readRunProps(p, currentRun);
                    } else if ("t".equals(tag) && currentRun != null) {
                        currentRun.text += p.nextText();
                    } else if ("tab".equals(tag) && currentRun != null) {
                        currentRun.text += " ";
                    } else if ("br".equals(tag) && currentRun != null) {
                        currentRun.text += "\n";
                    } else if ("drawing".equals(tag) || "pict".equals(tag)) {
                        Run run = currentRun != null ? currentRun : newRun(currentPara);
                        readDrawing(p, run);
                    } else if ("numPr".equals(tag) && currentPara != null) {
                        readNumPr(p, currentPara);
                    } else if ("sectPr".equals(tag)) {
                        readSection(p);
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String tag = local(p.getName());
                    if ("p".equals(tag) && currentPara != null) {
                        if (cellParas != null && currentTable != null && currentCell != null) {
                            cellParas.add(currentPara);
                        } else if (!currentPara.runs.isEmpty()
                                || currentPara.numId != null) {
                            target.add(new ParaBlock(currentPara));
                        }
                        currentPara = null;
                        currentRun = null;
                    } else if ("tc".equals(tag)) {
                        currentCell = null;
                        cellParas = null;
                    } else if ("tr".equals(tag)) {
                        currentRow = null;
                    } else if ("tbl".equals(tag) && currentTable != null) {
                        Table finished = currentTable;
                        currentTable = null;
                        List<Block> parent = stack.isEmpty() ? blocks : stack.remove(stack.size() - 1);
                        target = parent;
                        if (!finished.rows.isEmpty()) parent.add(new TableBlock(finished));
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readTableProps(XmlPullParser p, Table table) {
        try {
            int depth = 1;
            int event;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event != XmlPullParser.START_TAG) continue;
                depth++;
                if ("tblBorders".equals(local(p.getName()))) {
                    table.borders = new Borders();
                    readBorders(p, table.borders);
                    depth--; // readBorders 已消费掉结束标签
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readBorders(XmlPullParser p, Borders out) {
        try {
            int depth = 1;
            int event;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event != XmlPullParser.START_TAG) continue;
                depth++;
                String tag = local(p.getName());
                Border b = borderOf(p);
                if ("top".equals(tag)) out.top = b;
                else if ("left".equals(tag) || "start".equals(tag)) out.left = b;
                else if ("bottom".equals(tag)) out.bottom = b;
                else if ("right".equals(tag) || "end".equals(tag)) out.right = b;
                else if ("insideH".equals(tag)) out.insideH = b;
                else if ("insideV".equals(tag)) out.insideV = b;
            }
        } catch (Exception ignored) {
        }
    }

    private Border borderOf(XmlPullParser p) {
        Border b = new Border();
        String val = attr(p, "val");
        if (val == null || "nil".equals(val) || "none".equals(val)) {
            b.style = 0;
            return b;
        }
        if ("double".equals(val)) b.style = 2;
        else if (val.startsWith("dashed")) b.style = 3;
        else if (val.startsWith("dotted")) b.style = 4;
        else b.style = 1;
        String sz = attr(p, "sz");
        b.width = sz == null ? 0.5f : Math.max(0.3f, parseInt(sz, 4) / 8f);
        int color = colorOf(attr(p, "color"));
        b.color = color == -1 ? 0xFF000000 : color;
        return b;
    }

    private void readCellProps(XmlPullParser p, Cell cell) {
        try {
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("tcBorders".equals(tag)) {
                        cell.borders = new Borders();
                        readBorders(p, cell.borders);
                        depth--;
                    } else if ("gridSpan".equals(tag)) cell.gridSpan = parseInt(attr(p, "val"), 1);
                    else if ("vMerge".equals(tag)) {
                        String v = attr(p, "val");
                        cell.vMerge = (v == null || v.isEmpty() || "continue".equals(v)) ? 2 : 1;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readRowProps(XmlPullParser p, Row row) {
        try {
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event == XmlPullParser.START_TAG) {
                    String tag = local(p.getName());
                    if ("trHeight".equals(tag)) {
                        row.height = Math.max(row.height, twips(p, "val"));
                    } else if ("tblHeader".equals(tag)) {
                        row.header = !"0".equals(attr(p, "val"));
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("Docx", "parseBody failed", e);
        }
    }

    private void readParaProps(XmlPullParser p, Para para) {
        try {
            String styleId = null;
            boolean inNum = false;
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) {
                    depth--;
                    if ("numPr".equals(local(p.getName()))) inNum = false;
                    continue;
                }
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("numPr".equals(tag)) {
                        inNum = true;
                        continue;
                    }
                    if (inNum) {
                        if ("numId".equals(tag)) para.numId = attr(p, "val");
                        else if ("ilvl".equals(tag)) para.numLevel = parseInt(attr(p, "val"), 0);
                        continue;
                    }
                    if ("pStyle".equals(tag)) styleId = attr(p, "val");
                    else if ("jc".equals(tag)) para.align = alignOf(attr(p, "val"));
                    else if ("ind".equals(tag)) {
                        // 中文 Word 的缩进常用“字符”单位（*Chars，1/100 字符）：
                        // firstLineChars="200" 就是首行缩进 2 个字。Word 优先用 *Chars，
                        // 与之配套的 firstLine（twips）只是回退值。不解析 *Chars 会让
                        // 中文文档的缩进量偏小，段落起行位置与原文档不一致。
                        para.indentLeft = twips(p, "left") > 0 ? twips(p, "left") : twips(p, "start");
                        para.indentRight = twips(p, "right") > 0 ? twips(p, "right") : twips(p, "end");
                        int leftChars = parseInt(attr(p, "leftChars"), -1);
                        if (leftChars < 0) leftChars = parseInt(attr(p, "startChars"), -1);
                        if (leftChars > 0) para.indentLeftChars = leftChars / 100f;
                        para.firstLine = twips(p, "firstLine") > 0 ? twips(p, "firstLine") : -twips(p, "hanging");
                        // hangingChars 用负数表示首行缩进为负（悬挂）
                        int firstChars = parseInt(attr(p, "firstLineChars"), -1);
                        if (firstChars != -1) {
                            para.firstLineChars = firstChars / 100f;
                        } else {
                            int hangChars = parseInt(attr(p, "hangingChars"), -1);
                            if (hangChars > 0) para.firstLineChars = -hangChars / 100f;
                        }
                    } else if ("spacing".equals(tag)) {
                        para.spaceBefore = twips(p, "before");
                        para.spaceAfter = twips(p, "after");
                        int lr = parseInt(attr(p, "line"), 0);
                        if (lr > 0) {
                            para.lineRaw = lr;
                            para.lineExplicit = true;
                            para.lineRule = lineRule(attr(p, "lineRule"));
                        }
                    } else if ("pageBreakBefore".equals(tag)) {
                        para.pageBreakBefore = !"0".equals(attr(p, "val"));
                    }
                }
            }
            Style style = resolveStyle(styleId);
            if (style != null) {
                if (para.align == 0 && style.align != null) para.align = style.align;
                if (para.indentLeft == 0 && style.indentLeft != null) para.indentLeft = style.indentLeft;
                if (para.firstLine == 0 && style.firstLine != null) para.firstLine = style.firstLine;
                if (para.spaceAfter == 0 && style.spaceAfter != null) para.spaceAfter = style.spaceAfter;
                if (para.spaceBefore == 0 && style.spaceBefore != null) para.spaceBefore = style.spaceBefore;
                if (para.lineRaw == 0 && style.lineRaw != null) {
                    para.lineRaw = style.lineRaw;
                    para.lineExplicit = true;
                }
                if (para.lineRule == 0 && style.lineRule != null) para.lineRule = style.lineRule;
                if (style.size != null) para.styleSize = style.size;
                if (style.bold != null) para.styleBold = style.bold;
                if (style.italic != null) para.styleItalic = style.italic;
                if (style.color != null) para.styleColor = style.color;
                if (style.font != null) para.styleFont = style.font;
            }
            if (para.align == 0) para.align = defaultAlign;
            if (para.indentLeft == 0) para.indentLeft = defaultIndentLeft;
            if (para.spaceAfter == 0) para.spaceAfter = defaultSpacingAfter;
            if (para.lineRaw == 0) {
                // 文档没写行距：按单倍处理（lineExplicit 保持 false），
                // 是否套文档网格由 buildLayout 判断。
                para.lineRaw = defaultLine;
                para.lineExplicit = defaultLineExplicit;
            }
        } catch (Exception ignored) {
        }
    }

    private void readNumPr(XmlPullParser p, Para para) {
        try {
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("numId".equals(tag)) para.numId = attr(p, "val");
                    else if ("ilvl".equals(tag)) para.numLevel = parseInt(attr(p, "val"), 0);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readRunProps(XmlPullParser p, Run run) {
        try {
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("b".equals(tag)) run.bold = !"0".equals(attr(p, "val"));
                    else if ("i".equals(tag)) run.italic = !"0".equals(attr(p, "val"));
                    else if ("u".equals(tag)) run.underline = !"none".equals(attr(p, "val"));
                    else if ("strike".equals(tag)) run.strike = true;
                    else if ("sz".equals(tag)) run.size = halfPoints(p);
                    else if ("color".equals(tag)) run.color = colorOf(attr(p, "val"));
                    else if ("rFonts".equals(tag)) run.font = fontOf(p);
                    else if ("vertAlign".equals(tag)) run.vertAlign = vertAlignOf(attr(p, "val"));
                    else if ("caps".equals(tag)) run.caps = true;
                    else if ("smallCaps".equals(tag)) run.smallCaps = true;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readDrawing(XmlPullParser p, Run run) {
        float w = 0, h = 0;
        String relId = null;
        try {
            int depth = 1;
            while (depth > 0) {
                int event = p.next();
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("extent".equals(tag)) {
                        w = parseInt(attr(p, "cx"), 0) / 12700f;
                        h = parseInt(attr(p, "cy"), 0) / 12700f;
                    } else if ("blip".equals(tag)) {
                        relId = p.getAttributeValue(null, "r:embed");
                        if (relId == null) relId = p.getAttributeValue(null, "embed");
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    depth--;
                }
            }
        } catch (Exception ignored) {
        }
        if (relId == null || w <= 0 || h <= 0) return;
        Bitmap bmp = image(relId, w, h);
        if (bmp == null) return;
        run.image = bmp;
        run.imgW = w;
        run.imgH = h;
        run.text += "\uFFFC";
    }

    private void readSection(XmlPullParser p) {
        try {
            int event;
            int depth = 1;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) { depth--; continue; }
                if (event == XmlPullParser.START_TAG) {
                    depth++;
                    String tag = local(p.getName());
                    if ("headerReference".equals(tag)) {
                        if (headerRelId == null) headerRelId = p.getAttributeValue(null, "r:id");
                    } else if ("footerReference".equals(tag)) {
                        if (footerRelId == null) footerRelId = p.getAttributeValue(null, "r:id");
                    } else if ("pgSz".equals(tag)) {
                        float w = twips(p, "w");
                        float h = twips(p, "h");
                        if (w > 0 && h > 0) {
                            pageW = w;
                            pageH = h;
                        }
                    } else if ("pgMar".equals(tag)) {
                        marginL = twips(p, "left");
                        marginR = twips(p, "right");
                        marginT = twips(p, "top");
                        marginB = twips(p, "bottom");
                    } else if ("docGrid".equals(tag)) {
                        // 文档网格（ECMA-376 §17.6.5）。只有 type 明确表示“行网格”时
                        // 才把行距取整到 linePitch：
                        //   lines / linesAndChars → 有行网格，正文行距按网格对齐
                        //   snapToChars / none / 缺省 → 不做行取整
                        // 实测依据：<w:docGrid w:type="lines" w:linePitch="312"/> 的文档
                        // Word 行距 31.0pt（14pt 等线 18.96pt 取 2 格）；而仅写
                        // <w:docGrid w:linePitch="360"/>（无 type）的文档 Word 行距
                        // 23.5pt = 12pt 宋体 15.6pt × 1.5，并未套 18pt 网格。
                        // 所以绝不能“有 linePitch 就取整”。
                        String type = attr(p, "type");
                        boolean lineGrid = "lines".equals(type)
                                || "linesAndChars".equals(type) || "lineAndChars".equals(type);
                        gridPitch = lineGrid ? twips(p, "linePitch") : 0f;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** 编号只在解析后计算一次，排版时直接用结果。 */
    private void resolveNumbers() {
        for (Block block : blocks) {
            if (block instanceof ParaBlock) {
                Para para = ((ParaBlock) block).para;
                if (para.numId != null && !"0".equals(para.numId)) {
                    para.label = numberLabel(para);
                }
            }
        }
    }

    /** 读取页眉页脚部件，只处理文字与页码域。 */
    private void loadHeaderFooter() {
        parseSimplePart(rels.get(headerRelId), headerParas, false);
        parseSimplePart(rels.get(footerRelId), footerParas, true);
    }

    private void parseSimplePart(String target, List<Para> out, boolean isFooter) {
        if (target == null || target.isEmpty()) return;
        String path = target.startsWith("/") ? target.substring(1) : "word/" + target;
        byte[] data = zip.get(path);
        if (data == null) return;
        try {
            XmlPullParser p = newParser(data);
            Para para = null;
            Run run = null;
            int inField = 0;
            int event;
            while ((event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = local(p.getName());
                    if ("p".equals(tag)) {
                        para = new Para();
                        run = null;
                    } else if ("pPr".equals(tag) && para != null) {
                        readSimpleParaProps(p, para);
                    } else if ("r".equals(tag) && para != null) {
                        run = new Run();
                        run.size = 0;
                        para.runs.add(run);
                    } else if ("rPr".equals(tag) && run != null) {
                        readRunProps(p, run);
                    } else if ("t".equals(tag) && run != null) {
                        String text = p.nextText();
                        if (inField == 0) run.text += text;
                    } else if ("fldSimple".equals(tag) && para != null && run != null) {
                        inField++;
                        String instr = p.getAttributeValue(null, "w:instr");
                        if (instr == null) instr = p.getAttributeValue(null, "instr");
                        if (instr != null) {
                            String field = " " + instr.trim().toUpperCase() + " ";
                            if (field.contains(" PAGE ")) {
                                run.text += "\u0001PAGE\u0001";
                                if (isFooter) footerNeedsPageNo = true;
                            } else if (field.contains(" NUMPAGES ")) {
                                run.text += "\u0001TOTAL\u0001";
                                if (isFooter) footerNeedsTotal = true;
                            }
                        }
                    } else if ("instrText".equals(tag) && run != null) {
                        String instr = p.nextText();
                        String field = " " + (instr == null ? "" : instr.trim().toUpperCase()) + " ";
                        if (field.contains(" PAGE ")) {
                            run.text += "\u0001PAGE\u0001";
                            if (isFooter) footerNeedsPageNo = true;
                        } else if (field.contains(" NUMPAGES ")) {
                            run.text += "\u0001TOTAL\u0001";
                            if (isFooter) footerNeedsTotal = true;
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String endTag = local(p.getName());
                    if ("fldSimple".equals(endTag) && inField > 0) inField--;
                    if ("p".equals(endTag) && para != null) {
                        if (!para.runs.isEmpty()) out.add(para);
                        para = null;
                        run = null;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readSimpleParaProps(XmlPullParser p, Para para) {
        try {
            int depth = 1;
            int event;
            while (depth > 0 && (event = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.END_TAG) {
                    depth--;
                    continue;
                }
                if (event != XmlPullParser.START_TAG) continue;
                depth++;
                String tag = local(p.getName());
                if ("jc".equals(tag)) para.align = alignOf(attr(p, "val"));
            }
        } catch (Exception ignored) {
        }
    }

    private void applySection() {
        if (marginL <= 0) marginL = 72;
        if (marginR <= 0) marginR = 72;
        if (marginT <= 0) marginT = 72;
        if (marginB <= 0) marginB = 72;
        // 记录整页尺寸，供 configure() 计算 Word 页边距占比
        fullPageW = pageW;
        fullPageH = pageH;
        // 页面尺寸取"内容区"：页边距由打印参数的几何控制，这里不再重复加
        pageW = Math.max(120f, pageW - marginL - marginR);
        pageH = Math.max(120f, pageH - marginT - marginB);
    }

    /* ---------------- 排版 ---------------- */

    private static final class Laid {
        final List<Line> lines = new ArrayList<>();
        float height;
    }

    private static final class Line {
        Block block;
        WordTextLayout layout;
        Table table;
        android.graphics.Bitmap image;
        float imgW, imgH;
        boolean imageCentered;
        int sliceStart, sliceEnd;
        boolean repeatHeader;
        // 段落跨页拆行：layout 中 [lineStart, lineEnd) 这几行，-1 表示整段绘制
        int lineStart = -1, lineEnd = -1;
        float y;
        float height;
        float indent;
    }

    @Override
    public String title() {
        return docTitle;
    }

    @Override
    public boolean isReflowable() {
        return true;
    }

    @Override
    public float[] ownMargins() {
        // Word 的页边距属于文档版式，必须优先于打印设置的默认边距
        return new float[]{marginL, marginT, marginR, marginB};
    }

    @Override
    public int pageCount() {
        return Math.max(1, pages.size());
    }

    @Override
    public float pageWidthPt(int index) {
        // 以 docx 整页为绘制基准，页边距在 drawPage 里按偏移体现，
        // 这样字号、行宽、页边距三者的比例与 Word 完全一致。
        return fullPageW > 0 ? fullPageW : (layoutWidth > 0 ? layoutWidth : pageW);
    }

    @Override
    public float pageHeightPt(int index) {
        return fullPageH > 0 ? fullPageH : (layoutHeight > 0 ? layoutHeight : pageH);
    }

    @Override
    public void configure(float contentWidthPt, float contentHeightPt) {
        super.configure(contentWidthPt, contentHeightPt);

        // 始终按 docx 自己的内容宽排版：字号、缩进、列表挂起都是相对这个宽度设计的。
        // 换成 App 的纸张内容宽会改变每行字数，进而改变换行位置和总行数。
        // 打印时整体等比缩放，页边距按比例保留。
        layoutWidth = pageW;
        layoutHeight = pageH;

        android.util.Log.i("PhonePrint", "DocxDoc.configure: contentW=" + pageW + "x" + pageH
                + " margins=" + marginL + "," + marginR + "," + marginT + "," + marginB
                + " fullPage=" + fullPageW + "x" + fullPageH);

        if (pages.isEmpty() || Math.abs(layoutWidth - lastLayoutWidth) > 0.5f) {
            lastLayoutWidth = layoutWidth;
            layout(layoutWidth, layoutHeight);
        }
    }

    private void layout(float width, float height) {
        pages.clear();
        Laid page = new Laid();
        float y = 0;
        float gap = 0;
        for (Block block : blocks) {
            if (block instanceof ParaBlock) {
                Para para = ((ParaBlock) block).para;
                Run imageRun = imageRunOf(para);
                if (imageRun != null) {
                    if (para.pageBreakBefore && !page.lines.isEmpty()) {
                        pages.add(page);
                        page = new Laid();
                        y = 0;
                    }
                    float h = imageRun.imgH + para.spaceBefore + para.spaceAfter;
                    if (y + h > height && !page.lines.isEmpty()) {
                        pages.add(page);
                        page = new Laid();
                        y = 0;
                    }
                    Line line = new Line();
                    line.block = block;
                    line.image = imageRun.image;
                    line.imgW = imageRun.imgW;
                    line.imgH = imageRun.imgH;
                    line.imageCentered = para.align == 1;
                    line.y = y + para.spaceBefore;
                    line.height = h;
                    page.lines.add(line);
                    y += h;
                    continue;
                }
                if (para.pageBreakBefore && !page.lines.isEmpty()) {
                    pages.add(page);
                    page = new Laid();
                    y = 0;
                    gap = 0;
                }
                WordTextLayout layout = buildLayout(para, width);
                // Word 的分页是“行级”的：段落放不下时按行拆开，前几行留在本页、
                // 其余行推到下一页，页面会一直排到下边距处。
                // 若整段移动，本页底部会留下一段空白，与原文档明显不一致。
                int lc = layout.lineCount();
                int startLine = 0;
                boolean first = true;   // 只有第一片带 spaceBefore，最后一片带 spaceAfter
                while (startLine < lc) {
                    float before = first ? para.spaceBefore : 0f;
                    float avail = height - y - before;
                    int n = 0;
                    // StaticLayout 的最后一行不会补行距，直接拿 getLineBottom 当高度
                    // 会让单行段落只剩字体高度。统一按 行数 × lineHeight 计算。
                    while (startLine + n < lc
                            && (n + 1) * para.lineHeight <= avail + 0.5f) {
                        n++;
                    }
                    if ((n == 0 || (n == 1 && startLine + n < lc)) && !page.lines.isEmpty()) {
                        // 本页一行也放不下；或只能放 1 行（孤行控制：Word 不会在页底
                        // 单独留一段的 1 行）——剩余部分整体推到下一页
                        pages.add(page);
                        page = new Laid();
                        y = 0;
                        continue;
                    }
                    if (n == 0) {
                        n = 1;  // 空页仍放不下单行（字号过大），强制放行避免死循环
                    }
                    if (lc - startLine - n == 1 && n >= 2) {
                        // 下页只余 1 行会形成孤行，拨一行过去凑成 2 行
                        n--;
                    }
                    boolean lastSlice = (startLine + n >= lc);
                    float sliceH = n * para.lineHeight;
                    Line line = new Line();
                    line.block = block;
                    line.layout = layout;
                    line.lineStart = startLine;
                    line.lineEnd = startLine + n;
                    line.y = y + before;
                    line.height = sliceH;
                    line.indent = 0;
                    page.lines.add(line);
                    y += before + sliceH + (lastSlice ? para.spaceAfter : 0f);
                    startLine += n;
                    first = false;
                    if (startLine < lc) {
                        pages.add(page);
                        page = new Laid();
                        y = 0;
                    }
                }
                gap = 0;
            } else if (block instanceof TableBlock) {
                Table table = ((TableBlock) block).table;
                measureTable(table, width);
                int total = table.rows.size();
                int rowIndex = 0;
                while (rowIndex < total) {
                    float headerH = 0;
                    if (table.headerRows > 0 && rowIndex > 0) {
                        for (int i = 0; i < table.headerRows && i < total; i++) {
                            headerH += table.rows.get(i).height;
                        }
                    }
                    float avail = height - y;
                    float used = headerH;
                    int start = rowIndex;
                    while (rowIndex < total && used + table.rows.get(rowIndex).height <= avail) {
                        used += table.rows.get(rowIndex).height;
                        rowIndex++;
                    }
                    if (rowIndex == start) {
                        if (!page.lines.isEmpty()) {
                            pages.add(page);
                            page = new Laid();
                            y = 0;
                            continue;
                        }
                        used += table.rows.get(rowIndex).height;
                        rowIndex++;
                    }
                    Line line = new Line();
                    line.block = block;
                    line.table = table;
                    line.sliceStart = start;
                    line.sliceEnd = rowIndex;
                    line.repeatHeader = headerH > 0;
                    line.y = y;
                    line.height = used;
                    page.lines.add(line);
                    y += used;
                    if (rowIndex < total) {
                        pages.add(page);
                        page = new Laid();
                        y = 0;
                    }
                }
                y += 6;
                gap = 0;
            }
        }
        pages.add(page);
    }

    private WordTextLayout buildLayout(Para para, float width) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        String label = para.label;
        float hanging = 0;
        if (label != null) {
            sb.append(label).append(' ');
            hanging = -measure(label + " ", sizeOf(para));
        }
        int labelLen = sb.length();
        for (Run run : para.runs) {
            int start = sb.length();
            sb.append(run.text);
            if (run.image != null) {
                continue;
            }
            float size = run.size > 0 ? run.size
                    : (para.styleSize > 0 ? para.styleSize : sizeOf(para));
            boolean bold = run.bold || para.styleBold;
            boolean italic = run.italic || para.styleItalic;
            int color = run.color != -1 ? run.color : para.styleColor;
            // 文档没指定字体时用正文字体（主题字体/宋体），不要落到系统黑体。
            // 黑体笔画明显比宋体粗，会让打印结果看起来“字更粗”。
            String font = run.font != null && !run.font.isEmpty() ? run.font
                    : (para.styleFont != null && !para.styleFont.isEmpty() ? para.styleFont : bodyFont());
            if (bold) sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (italic) sb.setSpan(new StyleSpan(android.graphics.Typeface.ITALIC), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (run.underline) sb.setSpan(new UnderlineSpan(), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (run.strike) sb.setSpan(new StrikethroughSpan(), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (color != -1) sb.setSpan(new ForegroundColorSpan(color), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            // 排版坐标系已经是“1 单位 = 1pt”（外层 Canvas 负责缩放到像素），
            // 因此字号必须按 pt 直接使用，不能传 true（那会被当成 dip 再乘设备密度，
            // 导致字号与行宽、行距的比例全部失真）。
            sb.setSpan(new AbsoluteSizeSpan(Math.round(size), false), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (run.vertAlign == 1) sb.setSpan(new SuperscriptSpan(), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (run.vertAlign == 2) sb.setSpan(new SubscriptSpan(), start, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (font != null && !font.isEmpty() && font.length() < 40) {
                sb.setSpan(new FontFamilySpan(resolveTypeface(font, bold)), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (sb.length() == 0) sb.append(" ");

        float spacingAdd = 0;
        float spacingMult = 1f;
        float lineHeight = 0;
        float size0 = sizeOf(para);
        String font0 = para.styleFont != null && !para.styleFont.isEmpty()
                ? para.styleFont : bodyFont();
        boolean bold0 = para.styleBold;
        // Word 的目标行高（单倍行距），东亚字体含 1.3 系数
        float fontLine = naturalLineHeight(size0, font0, bold0);
        // StaticLayout 的行高基准（不含 1.3 与 leading），二者差值必须用 add 补上
        float slBase = staticLayoutBase(size0, font0, bold0);
        // Word 的行高由段落内最高的一行决定（同段混排不同字号时取最大者）。
        // 逐 run 取字体行高最大值，避免大字号行被压扁。
        for (Run run : para.runs) {
            if (run.image != null) continue;
            float s = run.size > 0 ? run.size
                    : (para.styleSize > 0 ? para.styleSize : size0);
            String f = run.font != null && !run.font.isEmpty() ? run.font : font0;
            boolean b = run.bold || bold0;
            float lh = naturalLineHeight(s, f, b);
            if (lh > fontLine) {
                fontLine = lh;
                slBase = staticLayoutBase(s, f, b);
            }
        }

        // 按 OOXML 的 w:spacing 语义分三种情况。StaticLayout 的真实行高是
        // slBase * mult + add，因此把 Word 的目标行高 target 换算成
        // mult=1、add=target-slBase，两者等价且不受字体度量差异影响。
        float target;
        if (para.lineRule == 1) {
            // exact：固定行高，正文一律用这个值，与字号无关
            target = Math.max(1f, para.lineRaw / 20f);
            spacingAdd = target - slBase;
        } else if (para.lineRule == 2) {
            // atLeast：不小于该值，字号更大时按字体行高
            target = Math.max(para.lineRaw / 20f, fontLine);
            spacingAdd = target - slBase;
        } else {
            // auto：w:line 是“1/240 行”，240 = 单倍，360 = 1.5 倍。
            // 未声明行距时按单倍（Word 文档网格的默认行为）。
            float mult = para.lineExplicit && para.lineRaw > 0
                    ? Math.max(0.1f, para.lineRaw / 240f)
                    : 1f;
            target = fontLine * mult;

            // 文档网格（w:docGrid type="lines"）：中文排版下“单倍行距”不是字体行高，
            // 而是把字体行高向上取整到整数个网格行。这是 14pt 文档在 Word 里
            // 行距 31.2pt、而按字体算只有 18.2pt 的原因。
            if (gridPitch > 0) {
                int snap = Math.max(1, (int) Math.ceil(target / gridPitch - 1e-4f));
                target = snap * gridPitch;
            }
            spacingAdd = target - slBase;
        }
        // 每行（包括段落最后一行）在 Word 里都占满 target。
        // StaticLayout 不会给最后一行补行距，所以分页与段间距统一用这个值算。
        para.lineHeight = Math.max(1f, target);
        if (gridPitch > 0) {
            android.util.Log.i("PhonePrint", "line: size=" + size0 + " font=" + font0
                    + " fontLine=" + fontLine + " slBase=" + slBase
                    + " rule=" + para.lineRule + " raw=" + para.lineRaw
                    + " grid=" + gridPitch + " target=" + target + " add=" + spacingAdd);
        }

        // 缩进：字符单位（*Chars）优先于 twips。中文 Word 以字符为单位时，
        // 1 字符 = 1 个字号宽度，所以“缩进 2 字”= 2 × 字号。
        // 左缩进由调用方（drawPage）作为横坐标偏移处理；这里只传「首行相对左缩进的
        // 额外缩进」，否则会出现双重缩进、每行少排一个字。
        float left = para.indentLeftChars > 0
                ? para.indentLeftChars * size0
                : Math.max(0, para.indentLeft);
        float firstIndent = para.firstLineChars > -1.5f
                ? para.firstLineChars * size0
                : para.firstLine;
        if (label != null) firstIndent = hanging;
        // 左缩进与首行缩进合并成「首行起点」：Word 里首行实际从 left + firstLine
        // 开始。悬挂缩进时 firstLine 为负，首行会退回到 left 左侧（常见编号列表）。
        // 这里把整段统一按 max(0, left + firstLine) 平移，后续行从 left 起算，
        // 避免把左缩进叠加两次（列表样本实测曾整体右偏 16pt）。
        float firstLineStart = left + firstIndent;
        float shift = Math.max(0f, firstLineStart);
        para.indentOffset = Math.max(0f, Math.min(left, firstLineStart));
        float lineWidth = Math.max(30, width - para.indentOffset
                - Math.max(0, para.indentRight));
        float rowIndent = firstLineStart - para.indentOffset;
        if (rowIndent < 0) rowIndent = 0;
        // 交给按 Word 东亚规则实现的排版器：它会做标点压缩、中西文自动间距，
        // 断行点与 Word 一致（StaticLayout 不做这些，每行会少排一个字）。
        WordTextLayout out = new WordTextLayout(sb, lineWidth, rowIndent,
                size0, para.align == 3, para.lineHeight, para.align);
        return out;
    }

    private static Run imageRunOf(Para para) {
        if (para.runs.size() != 1) return null;
        Run run = para.runs.get(0);
        if (run.image == null) return null;
        String text = run.text == null ? "" : run.text.trim();
        if (!text.isEmpty() && !text.equals("\uFFFC")) return null;
        return run;
    }

    private static float measure(String text, float size) {
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    /**
     * 字体自然行高（Word 的“单倍行距”行高）。按 ECMA-376 的实际度量口径：
     * <ul>
     *   <li>普通字体：hhea.ascender − hhea.descender + hhea.lineGap</li>
     *   <li>东亚字体（OS/2 ulCodePageRange1 命中 932/936/949/950 之一）：
     *       1.3 × (hhea.ascender − hhea.descender)，忽略 lineGap 与 USWin/STypo</li>
     * </ul>
     * 东亚字体的 1.3 系数是最关键的差异：宋体 14pt 按 hhea+gap 算是 15.97pt，
     * 按 1.3 系数算是 18.20pt；Word 实测为 18.00pt，只有后者对得上。
     * 等线 18.96 vs 实测 19.00、微软雅黑 24.02 vs 实测 24.00，同样吻合。
     * 这是“任意字体都成立”的规则，不依赖字体名单。
     */
    private float naturalLineHeight(float size, String font, boolean bold) {
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(size);
        android.graphics.Typeface tf = null;
        if (font != null && !font.isEmpty() && font.length() < 40) {
            tf = resolveTypeface(font, bold);
            paint.setTypeface(tf);
        }
        android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
        // FontMetrics 的 ascent/descent 已是 hhea 值（不含 lineGap，lineGap 在 leading 里）
        float span = fm.descent - fm.ascent;
        boolean eastAsian = isEastAsianTypeface(tf, font);
        return eastAsian ? 1.3f * span : span + fm.leading;
    }

    /**
     * StaticLayout 计算行高时的基准：<code>(descent − ascent) × mult + add</code>。
     * 注意它既不乘东亚字体的 1.3 系数，也不加 leading。
     * 所以要把 Word 的目标行高换算成 add，必须减这个值而不是减 naturalLineHeight()，
     * 否则会少算 (naturalLineHeight − span)，行距偏小。
     */
    private float staticLayoutBase(float size, String font, boolean bold) {
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(size);
        if (font != null && !font.isEmpty() && font.length() < 40) {
            paint.setTypeface(resolveTypeface(font, bold));
        }
        android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
        return fm.descent - fm.ascent;
    }

    /**
     * 判断字体是否属于东亚字族。Word 的依据是 OS/2.ulCodePageRange1 中
     * Shift-JIS(17) / GB2312(18) / Wansung(19) / Big5(20) 任一位置位。
     * Android 的 Typeface 不暴露该位，但中文字体名与内置字体库覆盖了实际场景，
     * 这里用“内置中文字体”或“字体名含 CJK 特征”作为等价判据。
     */
    private boolean isEastAsianTypeface(android.graphics.Typeface tf, String font) {
        if (fonts != null && font != null && fonts.isEastAsian(font)) return true;
        if (font == null) return false;
        // 字体名回退判据：中文名或常见 CJK 拉丁名
        String f = font.toLowerCase(java.util.Locale.ROOT);
        if (f.matches(".*[\\u4e00-\\u9fff].*")) return true;
        return f.contains("simsun") || f.contains("simhei") || f.contains("simkai")
                || f.contains("simfang") || f.contains("nsimsun") || f.contains("deng")
                || f.contains("yahei") || f.contains("song") || f.contains("hei")
                || f.contains("kai") || f.contains("fang") || f.contains("ming")
                || f.contains("gothic") || f.contains("mincho") || f.contains("batang");
    }

    /**
     * 段落基准字号：run 显式字号 > 样式字号 > docDefaults 字号。
     * 样式字号必须参与，否则只靠样式定义字号的文档（很常见）会退回 10.5pt。
     */
    private float sizeOf(Para para) {
        for (Run run : para.runs) {
            if (run.size > 0) return run.size;
        }
        if (para.styleSize > 0) return para.styleSize;
        return defaultSize;
    }

    private float measureTable(Table table, float maxWidth) {
        float total = 0;
        for (float w : table.grid) total += w;
        if (total <= 0) {
            int cols = 1;
            for (Row row : table.rows) {
                int c = 0;
                for (Cell cell : row.cells) c += Math.max(1, cell.gridSpan);
                cols = Math.max(cols, c);
            }
            total = maxWidth;
            table.grid.clear();
            for (int i = 0; i < cols; i++) table.grid.add(maxWidth / cols);
        }
        if (total > maxWidth) {
            float k = maxWidth / total;
            for (int i = 0; i < table.grid.size(); i++) table.grid.set(i, table.grid.get(i) * k);
            total = maxWidth;
        }
        table.width = total;

        for (Row row : table.rows) {
            float rowH = 0;
            float x = 0;
            int idx = 0;
            for (Cell cell : row.cells) {
                float w = 0;
                for (int i = 0; i < Math.max(1, cell.gridSpan) && idx + i < table.grid.size(); i++) {
                    w += table.grid.get(idx + i);
                }
                cell.width = w;
                x += w;
                idx += Math.max(1, cell.gridSpan);
                if (cell.vMerge == 2) continue;
                float h = 0;
                for (Para para : cell.paras) {
                    WordTextLayout layout = buildLayout(para, w - 11);
                    h += layout.lineCount() * para.lineHeight
                            + para.spaceBefore + para.spaceAfter;
                }
                // 单元格上下各留约 1.2pt 的内边距，与 Word 的默认单元格边距一致。
                // 之前固定加 8pt，会让每一行高出一半（实测 23.6pt vs Word 16.1pt）。
                cell.height = Math.max(h + 2.4f, defaultSize + 2.4f);
                rowH = Math.max(rowH, cell.height);
            }
            row.height = rowH;
        }
        int headerRows = 0;
        for (Row row : table.rows) {
            if (!row.header) break;
            headerRows++;
        }
        table.headerRows = headerRows;

        float h = 0;
        for (Row row : table.rows) h += row.height;
        return h;
    }

    private Border edgeOf(Cell cell, Table table, int side, boolean outer, boolean anySpec) {
        if (cell != null && cell.borders != null) {
            Border b = sideBorder(cell.borders, side);
            if (b != null) return b;
        }
        if (table.borders != null) {
            Border b = outer ? sideBorder(table.borders, side)
                    : ((side == 0 || side == 2) ? table.borders.insideH : table.borders.insideV);
            if (b != null) return b;
        }
        if (!anySpec) {
            Border b = new Border();
            b.style = 1;
            b.width = 0.4f;
            b.color = 0xFF9A9A9A;
            return b;
        }
        return null;
    }

    private static Border sideBorder(Borders borders, int side) {
        switch (side) {
            case 0: return borders.top;
            case 1: return borders.left;
            case 2: return borders.bottom;
            case 3: return borders.right;
            default: return null;
        }
    }

    private void strokeBorder(Canvas canvas, Border b, float x1, float y1, float x2, float y2, Paint paint) {
        if (b == null || b.style == 0) return;
        paint.setColor(b.color);
        paint.setStrokeWidth(Math.max(0.3f, b.width));
        if (b.style == 3) {
            paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{3f, 2f}, 0));
        } else if (b.style == 4) {
            paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{1f, 1.5f}, 0));
        } else {
            paint.setPathEffect(null);
        }
        canvas.drawLine(x1, y1, x2, y2, paint);
        if (b.style == 2) {
            float dx = x2 - x1;
            float dy = y2 - y1;
            float len = (float) Math.hypot(dx, dy);
            if (len > 0) {
                float nx = -dy / len;
                float ny = dx / len;
                float off = Math.max(0.7f, b.width * 0.9f);
                canvas.drawLine(x1 + nx * off, y1 + ny * off, x2 + nx * off, y2 + ny * off, paint);
                canvas.drawLine(x1 - nx * off, y1 - ny * off, x2 - nx * off, y2 - ny * off, paint);
            }
        }
    }

    private void drawTableRange(Canvas canvas, Table table, int start, int end,
                                boolean repeatHeader, float top) {
        Paint border = new Paint();
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeCap(Paint.Cap.BUTT);

        boolean anySpec = table.borders != null;
        if (!anySpec) {
            for (Row r : table.rows) {
                for (Cell c : r.cells) {
                    if (c.borders != null) { anySpec = true; break; }
                }
                if (anySpec) break;
            }
        }

        List<Integer> rows = new ArrayList<>();
        if (repeatHeader && table.headerRows > 0) {
            for (int i = 0; i < table.headerRows && i < table.rows.size(); i++) rows.add(i);
        }
        for (int i = Math.max(0, start); i < Math.min(end, table.rows.size()); i++) rows.add(i);

        float y = top;
        for (int k = 0; k < rows.size(); k++) {
            Row row = table.rows.get(rows.get(k));
            float x = 0;
            int col = 0;
            for (Cell cell : row.cells) {
                float w = 0;
                for (int i = 0; i < Math.max(1, cell.gridSpan) && col + i < table.grid.size(); i++) {
                    w += table.grid.get(col + i);
                }
                float h = row.height;
                if (cell.vMerge == 1) {
                    for (int j = k + 1; j < rows.size(); j++) {
                        Row next = table.rows.get(rows.get(j));
                        int c2 = 0;
                        boolean cont = false;
                        for (Cell nc : next.cells) {
                            if (c2 == col && nc.vMerge == 2) {
                                h += next.height;
                                cont = true;
                            }
                            c2 += Math.max(1, nc.gridSpan);
                        }
                        if (!cont) break;
                    }
                }
                if (cell.vMerge != 2) {
                    int rowIdx = rows.get(k);
                    boolean outerTop = rowIdx == 0;
                    boolean outerBottom = rowIdx == table.rows.size() - 1;
                    boolean outerLeft = col == 0;
                    boolean outerRight = col + Math.max(1, cell.gridSpan) >= table.grid.size();
                    strokeBorder(canvas, edgeOf(cell, table, 0, outerTop, anySpec), x, y, x + w, y, border);
                    strokeBorder(canvas, edgeOf(cell, table, 2, outerBottom, anySpec), x, y + h, x + w, y + h, border);
                    strokeBorder(canvas, edgeOf(cell, table, 1, outerLeft, anySpec), x, y, x, y + h, border);
                    strokeBorder(canvas, edgeOf(cell, table, 3, outerRight, anySpec), x + w, y, x + w, y + h, border);
                    // 内容在单元格内垂直居中：先算总高，再按剩余空间对半分。
                    // 之前固定从 y+4 起画，单元格一高文字就贴顶（实测偏下 3~4pt）。
                    float contentH = 0f;
                    for (Para para : cell.paras) {
                        WordTextLayout l = buildLayout(para, w - 11);
                        contentH += l.lineCount() * para.lineHeight;
                    }
                    float ty = y + Math.max(1.2f, (h - contentH) / 2f);
                    for (Para para : cell.paras) {
                        WordTextLayout layout = buildLayout(para, w - 11);
                        canvas.save();
                        canvas.translate(x + 5.5f, ty);
                        layout.draw(canvas);
                        canvas.restore();
                        ty += layout.lineCount() * para.lineHeight;
                    }
                }
                x += w;
                col += Math.max(1, cell.gridSpan);
            }
            y += row.height;
        }
    }


    /** 该行所属段落的行高（WordTextLayout 内部按此步进）。 */
    private static float paraLineHeight(Line line) {
        if (line.block instanceof ParaBlock) {
            return ((ParaBlock) line.block).para.lineHeight;
        }
        return 0f;
    }

    /* ---------------- 绘制 ---------------- */

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        if (pages.isEmpty()) layout(pageW, pageH);
        // 按宽度等比缩放：宽度决定每行字数和换行位置，必须严格贴合纸宽。
        // 若用 min(宽比, 高比)，高度一旦成为约束项，宽度就会缩不满，
        // 表现为右边距比左边距大、文字看起来偏小。
        float baseW = fullPageW > 0 ? fullPageW : pageW;
        float scale = dest.width() / baseW;
        canvas.save();
        canvas.translate(dest.left, dest.top);
        canvas.scale(scale, scale);
        // 内容区左上角（页边距内缩）
        canvas.translate(marginL, marginT);
        if (index < pages.size()) {
            Laid page = pages.get(index);
            for (Line line : page.lines) {
                float y = line.y;
                if (line.image != null) {
                    float x = line.imageCentered
                            ? Math.max(0, (layoutWidth - line.imgW) / 2f) : 0f;
                    android.graphics.RectF dst = new android.graphics.RectF(
                            x, y, x + line.imgW, y + line.imgH);
                    canvas.drawBitmap(line.image, null, dst, null);
                } else if (line.layout != null) {
                    canvas.save();
                    // 段落跨页时只画本页那几行；WordTextLayout 的行高就是
                    // para.lineHeight，因此按行号裁剪即可，无需再算行顶偏移。
                    float indentX = 0f;
                    if (line.block instanceof ParaBlock) {
                        indentX = ((ParaBlock) line.block).para.indentOffset;
                    }
                    canvas.translate(indentX, y);
                    line.layout.drawRange(canvas, line.lineStart, line.lineEnd,
                            line.lineStart * paraLineHeight(line));
                    canvas.restore();
                } else if (line.table != null) {
                    canvas.save();
                    canvas.translate(0, y);
                    drawTableRange(canvas, line.table, line.sliceStart, line.sliceEnd,
                            line.repeatHeader, 0);
                    canvas.restore();
                }
            }
        }
        canvas.restore();
    }

    @Override
    public void drawDecorations(int index, Canvas canvas, RectF dest, int dpi) {
        if (headerParas.isEmpty() && footerParas.isEmpty()) return;
        float baseW = fullPageW > 0 ? fullPageW : (layoutWidth > 0 ? layoutWidth : pageW);
        float scale = Math.max(0.1f, dest.width() / baseW);
        // 贴着内容区上下沿放置，避免与用户设置的页边距冲突
        float headerY = -14f;
        float footerY = dest.height() / scale + 4f;
        canvas.save();
        canvas.translate(dest.left, dest.top);
        canvas.scale(scale, scale);
        drawHeaderFooter(canvas, index, headerY, footerY);
        canvas.restore();
    }

    /** 页眉画在内容区上方（负 y），页脚画在内容区下方。 */
    private void drawHeaderFooter(Canvas canvas, int index, float headerY, float footerY) {
        int total = Math.max(1, pages.size());
        float y = headerY;
        for (Para para : headerParas) {
            WordTextLayout layout = hfLayout(para, pageW, index, total);
            canvas.save();
            canvas.translate(0, y);
            layout.draw(canvas);
            canvas.restore();
            y += layout.lineCount() * para.lineHeight;
        }
        float footerHeight = 0;
        List<WordTextLayout> footers = new ArrayList<>();
        for (Para para : footerParas) {
            WordTextLayout layout = hfLayout(para, pageW, index, total);
            footers.add(layout);
            footerHeight += layout.lineCount() * para.lineHeight;
        }
        if (!footers.isEmpty()) {
            float fy = footerY;
            for (int k = 0; k < footers.size(); k++) {
                WordTextLayout layout = footers.get(k);
                canvas.save();
                canvas.translate(0, fy);
                layout.draw(canvas);
                canvas.restore();
                fy += layout.lineCount() * footerParas.get(k).lineHeight;
            }
        }
    }

    private WordTextLayout hfLayout(Para src, float width, int index, int total) {
        Para copy = new Para();
        copy.align = src.align;
        copy.indentLeft = src.indentLeft;
        copy.firstLine = src.firstLine;
        copy.lineRaw = src.lineRaw;
        copy.lineRule = src.lineRule;
        copy.spaceBefore = src.spaceBefore;
        copy.spaceAfter = src.spaceAfter;
        for (Run r : src.runs) {
            Run n = new Run();
            n.bold = r.bold;
            n.italic = r.italic;
            n.underline = r.underline;
            n.size = r.size;
            n.color = r.color;
            n.font = r.font;
            String text = r.text == null ? "" : r.text;
            text = text.replace("\u0001PAGE\u0001", String.valueOf(index + 1));
            text = text.replace("\u0001TOTAL\u0001", String.valueOf(total));
            n.text = text;
            copy.runs.add(n);
        }
        return buildLayout(copy, width);
    }

    @Override
    public void close() {
        for (Bitmap bmp : imageCache.values()) {
            if (bmp != null) bmp.recycle();
        }
        imageCache.clear();
    }

    /* ---------------- 工具 ---------------- */

    private Para newPara() {
        return new Para();
    }

    private Run newRun(Para para) {
        Run run = new Run();
        run.size = 0;
        para.runs.add(run);
        return run;
    }

    private Table newTable() {
        return new Table();
    }

    private static XmlPullParser newParser(byte[] data) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(new ByteArrayInputStream(data), "UTF-8");
        return p;
    }

    /** 关闭命名空间处理后，getName() 会带 w:/r: 前缀，这里统一去掉。 */
    private static String local(String name) {
        if (name == null) return "";
        int i = name.indexOf(':');
        return i < 0 ? name : name.substring(i + 1);
    }

    private static String attr(XmlPullParser p, String name) {
        String value = p.getAttributeValue(null, "w:" + name);
        if (value == null) value = p.getAttributeValue(null, name);
        return value;
    }

    /** 读取 twips 属性并转成点。 */
    private static float twips(XmlPullParser p, String name) {
        String v = attr(p, name);
        if (v == null || v.isEmpty()) return 0;
        try {
            return Integer.parseInt(v.trim()) / 20f;
        } catch (Exception e) {
            return 0;
        }
    }

    private static float halfPoints(XmlPullParser p) {
        String v = attr(p, "val");
        if (v == null) v = attr(p, "sz");
        if (v == null) return 0;
        try {
            return Integer.parseInt(v.trim()) / 2f;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int parseInt(String v, int def) {
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static int lineRule(String v) {
        if ("exact".equals(v)) return 1;
        if ("atLeast".equals(v)) return 2;
        return 0;
    }

    private static int alignOf(String v) {
        if (v == null) return 0;
        switch (v) {
            case "center":
                return 1;
            case "right":
            case "end":
                return 2;
            default:
                return 0;
        }
    }

    private static int vertAlignOf(String v) {
        if ("superscript".equals(v)) return 1;
        if ("subscript".equals(v)) return 2;
        return 0;
    }

    private static int colorOf(String v) {
        if (v == null || v.isEmpty() || "auto".equals(v)) return -1;
        try {
            return 0xFF000000 | (int) Long.parseLong(v, 16);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String fontOf(XmlPullParser p) {
        String font = attr(p, "eastAsia");
        if (font == null || font.isEmpty()) font = attr(p, "ascii");
        if (font == null || font.isEmpty()) font = attr(p, "hAnsi");
        return font;
    }

    /**
     * 读取主题里的正文字体。中文文档常常只写 rFonts hint="eastAsia"，
     * 真正的字体名放在 theme1.xml 里；不读主题就会落到 Android 默认中文字体
     * （黑体，笔画明显更粗），行高也会算错。
     *
     * <p>优先级按 OOXML 主题字体规则：
     * <ol>
     *   <li><code>&lt;a:ea typeface="..."/&gt;</code> 非空时直接用它</li>
     *   <li>否则找 <code>&lt;a:font script="Hans"/&gt;</code>（简体中文脚本字体）</li>
     *   <li>再否则用 <code>&lt;a:latin/&gt;</code></li>
     * </ol>
     * 第 2 条是关键：很多文档的 a:ea 是空的，真正的中文字体只写在
     * <code>&lt;a:font script="Hans" typeface="等线"/&gt;</code> 里。
     * </p>
     */
    private void parseTheme() {
        byte[] data = zip.get("word/theme/theme1.xml");
        if (data == null) return;
        try {
            String xml = new String(data, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("<a:minorFont>.*?</a:minorFont>", java.util.regex.Pattern.DOTALL)
                    .matcher(xml);
            if (!m.find()) return;
            String block = m.group();
            // 1) a:ea
            java.util.regex.Matcher ea = java.util.regex.Pattern
                    .compile("<a:ea\\s+typeface=\"([^\"]*)\"").matcher(block);
            if (ea.find() && !ea.group(1).isEmpty() && !ea.group(1).startsWith("+")) {
                themeEastAsiaFont = ea.group(1);
                return;
            }
            // 2) script="Hans"（简体中文）
            java.util.regex.Matcher hans = java.util.regex.Pattern
                    .compile("<a:font\\s+script=\"Hans\"\\s+typeface=\"([^\"]*)\"").matcher(block);
            if (hans.find() && !hans.group(1).isEmpty() && !hans.group(1).startsWith("+")) {
                themeEastAsiaFont = hans.group(1);
                return;
            }
            // 3) a:latin
            java.util.regex.Matcher latin = java.util.regex.Pattern
                    .compile("<a:latin\\s+typeface=\"([^\"]*)\"").matcher(block);
            if (latin.find() && !latin.group(1).isEmpty() && !latin.group(1).startsWith("+")) {
                themeEastAsiaFont = latin.group(1);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 文档没显式给字体时的正文字体。
     * Word 中文环境下 Normal 样式默认是宋体/等线，笔画比黑体细，
     * 这里优先用主题字体，其次回退宋体，避免落到系统黑体导致“文字变粗”。
     */
    private String bodyFont() {
        if (themeEastAsiaFont != null && !themeEastAsiaFont.isEmpty()) return themeEastAsiaFont;
        // Word 中文 Normal 样式的默认字体就是宋体
        return "宋体";
    }

    /** 把文档里的字体名映射到内置字体库；文档没写就用 Word 中文默认的宋体。 */
    private android.graphics.Typeface resolveTypeface(String font, boolean bold) {
        return fonts.resolve(font, bold);
    }

    /** 用真实 Typeface 渲染，避免 TypefaceSpan 按字体名匹配失败退回默认黑体。 */
    static final class FontFamilySpan extends android.text.style.MetricAffectingSpan {
        final android.graphics.Typeface typeface;

        FontFamilySpan(android.graphics.Typeface typeface) {
            this.typeface = typeface;
        }

        @Override
        public void updateMeasureState(android.text.TextPaint tp) {
            tp.setTypeface(typeface);
        }

        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            tp.setTypeface(typeface);
        }
    }

    /** 按目标尺寸绘制的图片 span。 */
    private static final class ImageSizeSpan extends ImageSpan {
        private final SizedDrawable drawable;

        ImageSizeSpan(Run run) {
            super(new SizedDrawable(run.image, run.imgW, run.imgH));
            drawable = (SizedDrawable) getDrawable();
        }

        @Override
        public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end,
                           android.graphics.Paint.FontMetricsInt fm) {
            if (fm != null) {
                fm.ascent = -drawable.getIntrinsicHeight();
                fm.descent = 0;
                fm.top = fm.ascent;
                fm.bottom = 0;
            }
            return drawable.getIntrinsicWidth();
        }
    }

    private static final class SizedDrawable extends Drawable {
        private final Bitmap bitmap;
        private final int w;
        private final int h;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        SizedDrawable(Bitmap bitmap, float wPt, float hPt) {
            this.bitmap = bitmap;
            this.w = Math.max(1, Math.round(wPt));
            this.h = Math.max(1, Math.round(hPt));
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawBitmap(bitmap, null, getBounds(), paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return w;
        }

        @Override
        public int getIntrinsicHeight() {
            return h;
        }
    }
}
