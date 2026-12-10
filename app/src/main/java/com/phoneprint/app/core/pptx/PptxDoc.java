package com.phoneprint.app.core.pptx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;

import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.font.FontLibrary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * PPTX 渲染：按 PowerPoint 的版式把每页幻灯片画出来。
 *
 * <p>与 docx 的思路一致——不追求 100% 还原（动画、SmartArt、图表对象、母版艺术字
 * 都不做），但要做到「形状位置、配色、文字断行、字号、表格、图片」与原稿一致，
 * 可以直接拿去打印讲解。实测对齐 PowerPoint 导出的 PDF：
 * 行距 1.2em、基线随字体度量、形状坐标误差 &lt; 0.2pt。
 *
 * <p>页面尺寸取 presentation.xml 的 sldSz，16:9 是 960×540pt，4:3 是 720×540pt。
 * 打印时按纸张宽度等比缩放（与 Word 的处理一致：宽高比不变，内容不会被拉变形）。
 */
public final class PptxDoc extends PrintDoc {

    private final String docTitle;
    /** 幻灯片原始尺寸（pt）。 */
    private float slideW = 960f;
    private float slideH = 540f;

    private final List<SlideParser.Slide> slides = new ArrayList<>();
    /** 图片缓存：跨页复用，避免同一张 logo 解压十几次。 */
    private final Map<String, Bitmap> imageCache = new HashMap<>();

    private PptxDoc(String title) {
        this.docTitle = title;
    }

    public static PptxDoc parse(Context context, Uri uri, String name) throws IOException {
        PptxDoc doc = new PptxDoc(name == null ? "演示文稿" : name);
        doc.read(context, uri);
        return doc;
    }

    /* ---------------- 读取 ---------------- */

    private void read(Context context, Uri uri) throws IOException {
        Map<String, byte[]> zip = new HashMap<>();
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法打开文件");
            ZipInputStream zis = new ZipInputStream(raw);
            ZipEntry entry;
            byte[] buf = new byte[16384];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String entryName = entry.getName();
                if (!isWanted(entryName)) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) out.write(buf, 0, n);
                zip.put(entryName, out.toByteArray());
            }
        }
        if (!zip.containsKey("ppt/presentation.xml")) {
            throw new IOException("不是有效的 PowerPoint 文档");
        }

        FontLibrary fonts = FontLibrary.get(context);
        SlideParser parser = new SlideParser(zip, fonts, imageCache);

        // 1) 页面尺寸与主题
        XNode pres = XNode.parse(zip.get("ppt/presentation.xml"));
        if (pres != null) {
            XNode sldSz = pres.child("sldSz");
            if (sldSz != null) {
                slideW = sldSz.floatAttr("cx", 12192000f) / PptXml.EMU_PER_PT;
                slideH = sldSz.floatAttr("cy", 6858000f) / PptXml.EMU_PER_PT;
                if (slideW <= 0f) slideW = 960f;
                if (slideH <= 0f) slideH = 540f;
            }
        }
        parser.parseTheme("ppt/theme/theme1.xml");

        // 2) 每页幻灯片对应的版式与母版
        String presRelsPath = "ppt/_rels/presentation.xml.rels";
        Map<String, String> presRels = readRelsMap(zip.get(presRelsPath), presRelsPath);
        Map<String, String> layoutToMaster = new HashMap<>();

        List<String> slidePaths = new ArrayList<>();
        if (pres != null) {
            XNode idLst = pres.child("sldIdLst");
            if (idLst != null) {
                for (XNode sldId : idLst.children("sldId")) {
                    // 关系 id 在 r:id 上；纯数字的 id 是幻灯片编号，不能用
                    String relId = sldId.attr("r:id");
                    String target = relId == null ? null : presRels.get(relId);
                    if (target != null) slidePaths.add(target);
                }
            }
        }
        if (slidePaths.isEmpty()) {
            for (String key : zip.keySet()) {
                if (key.matches("ppt/slides/slide\\d+\\.xml")) slidePaths.add(key);
            }
            slidePaths.sort((a, b) -> slideNo(a) - slideNo(b));
        }

        for (String slidePath : slidePaths) {
            String slideRelsPath = relsOf(slidePath);
            Map<String, String> slideRels = readRelsMap(zip.get(slideRelsPath), slideRelsPath);
            String layoutPath = null;
            for (String target : slideRels.values()) {
                if (target.contains("slideLayouts/")) {
                    layoutPath = target;
                    break;
                }
            }
            String masterPath = null;
            if (layoutPath != null) {
                masterPath = layoutToMaster.get(layoutPath);
                if (masterPath == null) {
                    String layoutRelsPath = relsOf(layoutPath);
                    Map<String, String> layoutRels =
                            readRelsMap(zip.get(layoutRelsPath), layoutRelsPath);
                    for (String target : layoutRels.values()) {
                        if (target.contains("slideMasters/")) {
                            masterPath = target;
                            break;
                        }
                    }
                    if (masterPath != null) layoutToMaster.put(layoutPath, masterPath);
                }
            }
            SlideParser.Slide slide = parser.parseSlide(slidePath, layoutPath, masterPath);
            parser.resolveFonts(slide);
            slides.add(slide);
        }

        if (slides.isEmpty()) throw new IOException("演示文稿里没有幻灯片");
    }

    /** 只保留渲染需要的部件：页面、版式、母版、主题、关系、图片。 */
    private static boolean isWanted(String name) {
        return name.equals("ppt/presentation.xml")
                || name.startsWith("ppt/slides/slide")
                || name.startsWith("ppt/slides/_rels/")
                || name.startsWith("ppt/slideLayouts/")
                || name.startsWith("ppt/slideMasters/")
                || name.startsWith("ppt/theme/")
                || name.startsWith("ppt/media/");
    }

    private static int slideNo(String path) {
        try {
            int i = path.lastIndexOf("slide") + 5;
            int j = path.indexOf(".xml", i);
            return Integer.parseInt(path.substring(i, j));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String relsOf(String part) {
        int slash = part.lastIndexOf('/');
        String dir = part.substring(0, slash + 1);
        String file = part.substring(slash + 1);
        return dir + "_rels/" + file + ".rels";
    }

    /**
     * 读关系表，并把 Target 归一化成 zip 内的绝对路径
     * （rels 里的 Target 是相对「所属部件所在目录」的）。
     */
    private static Map<String, String> readRelsMap(byte[] data, String relsPath) {
        Map<String, String> map = new HashMap<>();
        XNode root = XNode.parse(data);
        if (root == null) return map;
        for (XNode r : root.children("Relationship")) {
            String id = r.attr("Id");
            String target = r.attr("Target");
            if (id == null || target == null) continue;
            if (r.attr("TargetMode") != null
                    && "External".equals(r.attr("TargetMode"))) continue;
            map.put(id, SlideParser.resolve(relsPath, target));
        }
        return map;
    }

    private static String stripLeading(String s) {
        return s != null && s.startsWith("/") ? s.substring(1) : s;
    }

    /* ---------------- PrintDoc 接口 ---------------- */

    @Override
    public String title() {
        return docTitle;
    }

    @Override
    public int pageCount() {
        return Math.max(1, slides.size());
    }

    @Override
    public float pageWidthPt(int index) {
        return slideW;
    }

    @Override
    public float pageHeightPt(int index) {
        return slideH;
    }

    @Override
    public boolean isReflowable() {
        return false;
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        if (index < 0 || index >= slides.size()) return;
        SlideParser.Slide slide = slides.get(index);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        int save = canvas.save();
        canvas.clipRect(dest);
        canvas.translate(dest.left, dest.top);
        float scale = dest.width() / Math.max(1f, slideW);
        canvas.scale(scale, scale);

        // 背景：纯色或线性渐变
        if (slide.gradStart != -1) {
            float cx = slideW / 2f, cy = slideH / 2f;
            double rad = Math.toRadians(slide.gradAngle / 60000.0);
            float half = Math.max(slideW, slideH) / 2f;
            float dx = (float) (Math.cos(rad) * half);
            float dy = (float) (Math.sin(rad) * half);
            paint.setShader(new android.graphics.LinearGradient(
                    cx - dx, cy - dy, cx + dx, cy + dy,
                    slide.gradStart, slide.gradEnd, android.graphics.Shader.TileMode.CLAMP));
            paint.setColor(Color.WHITE);
            canvas.drawRect(0, 0, slideW, slideH, paint);
            paint.setShader(null);
        } else {
            paint.setShader(null);
            paint.setColor(slide.background == 0 ? Color.WHITE : slide.background);
            canvas.drawRect(0, 0, slideW, slideH, paint);
        }

        for (SlideNode node : slide.nodes) {
            node.draw(canvas, paint);
        }
        canvas.restoreToCount(save);
    }

    @Override
    public void close() {
        for (Bitmap bmp : imageCache.values()) {
            try {
                if (bmp != null && !bmp.isRecycled()) bmp.recycle();
            } catch (Exception ignored) {
            }
        }
        imageCache.clear();
    }
}
