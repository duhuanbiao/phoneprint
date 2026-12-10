package com.phoneprint.app.core;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** 把 PrintDoc 按打印参数排版成真正的 PDF 文件，或渲染成预览位图。 */
public final class PdfComposer {

    /**
     * 打印光栅化分辨率。
     *
     * <p>权衡清晰度与文件体积（实测 A4 十页文档）：
     * <ul>
     *   <li>200dpi → 3.7MB；0.3pt 细线不足 1 像素，会被反走样冲淡（灰度 50→126）</li>
     *   <li>300dpi → 6.0MB；细线稳定（灰度 50→97），但体积大 63%，微信传输易超限</li>
     *   <li>240dpi → 折中：细线约 1 像素，体积约 5MB</li>
     * </ul>
     * 分条光栅化让峰值内存只与单条位图有关（A4 240dpi 单条约 7.8MB）。
     */
    public static final int DPI_PRINT = 240;
    private static final int MAX_DUPLICATED_PAGES = 300;

    public interface Progress {
        void onProgress(float fraction, String message);
    }

    public static class Geo {
        public float pageW;
        public float pageH;
        public float contentW;
        public float contentH;
        public boolean landscape;
        public boolean rotate;
    }

    private PdfComposer() {
    }

    public static float marginPt(PrintSettings st) {
        return Math.max(0f, st.marginMm) * 72f / 25.4f;
    }

    public static Geo geometry(PrintDoc doc, PrintSettings st, int index) {
        return geometry(doc, st, index, false);
    }

    /**
     * @param portraitFeed 出纸方向是否固定为纵向。RAW 9100 直连打印机属于这种情况：
     *                     位图的宽度必须等于纸张的物理宽度，无法让打印机自己把横向版面转过来。
     *                     此时纸张尺寸不能翻转，横向版面改为整体旋转 90° 绘制。
     */
    public static Geo geometry(PrintDoc doc, PrintSettings st, int index, boolean portraitFeed) {
        PaperSize p = st.paper();
        float sw = Math.max(1f, doc.pageWidthPt(index));
        float sh = Math.max(1f, doc.pageHeightPt(index));
        boolean srcLandscape = sw > sh;

        boolean landscape;
        switch (st.orientation) {
            case PrintSettings.ORIENT_LANDSCAPE:
                landscape = true;
                break;
            case PrintSettings.ORIENT_PORTRAIT:
                landscape = false;
                break;
            default:
                landscape = srcLandscape;
                break;
        }

        Geo g = new Geo();
        if (portraitFeed) {
            // 纸张物理方向固定为纵向（RAW 9100 直连就是这种）：
            // 画布永远是纵向纸，宽度必须等于纸宽，否则内容会超出纸面被裁掉。
            // 只有用户明确选了「横向」才旋转版面；「自动」时保持内容正向、按纸宽缩放，
            // 这样打印出来是正的、完整的，而不是被放大到纸外。
            g.pageW = p.wPt;
            g.pageH = p.hPt;
            g.landscape = landscape;
            g.rotate = st.orientation == PrintSettings.ORIENT_LANDSCAPE && !doc.isReflowable();
            float m0 = marginPt(st);
            float w0 = g.rotate ? g.pageH : g.pageW;
            float h0 = g.rotate ? g.pageW : g.pageH;
            g.contentW = Math.max(36f, w0 - 2 * m0);
            g.contentH = Math.max(36f, h0 - 2 * m0);
            return g;
        }

        g.pageW = landscape ? p.hPt : p.wPt;
        g.pageH = landscape ? p.wPt : p.hPt;
        g.landscape = landscape;
        // 可重排内容（文本/表格）不需要旋转，直接按新宽度重新排版即可
        g.rotate = st.orientation != PrintSettings.ORIENT_AUTO
                && landscape != srcLandscape
                && !doc.isReflowable();

        float m = marginPt(st);
        float w = g.rotate ? g.pageH : g.pageW;
        float h = g.rotate ? g.pageW : g.pageH;
        g.contentW = Math.max(36f, w - 2 * m);
        g.contentH = Math.max(36f, h - 2 * m);
        return g;
    }

    /** 在已经建立好的页面画布上绘制某页内容。 */
    public static void drawContent(Canvas canvas, PrintDoc doc, PrintSettings st, Geo g, int index, int dpi) {
        // 文档自带版式（Word/RTF 等）用自己的页边距，不能再叠一层打印设置的边距，
        // 否则边距被放大，每行字数变少、换行位置和原文档不一致。
        boolean ownLayout = doc.ownMargins() != null;
        float m = ownLayout ? 0f : marginPt(st);
        int save = canvas.save();
        if (g.rotate) {
            canvas.translate(g.pageW, 0);
            canvas.rotate(90);
        }
        // 「实际大小」必须按整页排版：内容保持原始尺寸，此时再裁剪到边距内
        // 会把四边各切掉一个边距（A4 + 6.35mm 就是每边 18pt，页眉页脚都会被裁）。
        boolean fullBleed = ownLayout || st.scaleMode == PrintSettings.SCALE_ACTUAL;
        RectF area = fullBleed
                // 整页排版：边距由文档自己决定（drawPage 内缩），或用户要求原尺寸
                ? new RectF(0f, 0f, g.rotate ? g.pageH : g.pageW, g.rotate ? g.pageW : g.pageH)
                : new RectF(m, m, m + g.contentW, m + g.contentH);
        canvas.clipRect(area);

        float sw = Math.max(1f, doc.pageWidthPt(index));
        float sh = Math.max(1f, doc.pageHeightPt(index));
        float scale;
        switch (st.scaleMode) {
            case PrintSettings.SCALE_ACTUAL:
                scale = 1f;
                break;
            case PrintSettings.SCALE_PERCENT:
                scale = Math.max(0.05f, st.scalePercent / 100f);
                break;
            default:
                // 自带版式的文档按宽度贴合：宽度决定每行字数和换行位置。
                // 若把高度也算进 min()，高度稍紧就会连宽度一起缩小，
                // 结果右边留出一大块空白、左右边距不对称。
                scale = ownLayout
                        ? area.width() / sw
                        : Math.min(area.width() / sw, area.height() / sh);
                break;
        }
        float dw = sw * scale;
        float dh = sh * scale;
        float left = area.left + (area.width() - dw) / 2f;
        float top = area.top + (area.height() - dh) / 2f;
        RectF dest = new RectF(left, top, left + dw, top + dh);
        // 光栅化按目标纸面 dpi 出图（不要乘以 scale）：缩小绘制时位图会被重采样，
        // 多留一些原始像素反而比“刚好等大”更清晰。实测把 dpi 乘上 scale 后
        // 细线灰度反而从 97 退回 105，方向是反的。
        doc.drawPage(index, canvas, dest, dpi);
        canvas.restoreToCount(save);
        doc.drawDecorations(index, canvas, dest, dpi);
    }

    /**
     * 生成 PDF。
     *
     * @return 实际写入的页数
     */
    public static int build(PrintDoc doc, PrintSettings st, File out, Progress cb) throws IOException {
        int[] pages = st.resolvePages(doc.pageCount());
        if (pages.length == 0) throw new IOException("打印范围为空，请检查页码");

        Geo first = geometry(doc, st, pages[0]);
        if (doc.isReflowable()) {
            doc.configure(first.contentW, first.contentH);
            pages = st.resolvePages(doc.pageCount());
            if (pages.length == 0) throw new IOException("打印范围为空，请检查页码");
        }

        int copies = Math.max(1, st.copies);
        // N-up（讲义）：固定版式来源可以多张内容挤一张纸，页数先按 perSheet 折叠。
        // 可重排文本（Word/纯文本）本身就按纸宽分页，再折叠会破坏排版，所以忽略。
        int perSheet = doc.isReflowable() ? 1 : Math.max(1, Math.min(6, st.perSheet));
        int sheetCount = (pages.length + perSheet - 1) / perSheet;
        boolean duplicate = sheetCount * copies <= MAX_DUPLICATED_PAGES;
        int copyRounds = duplicate ? copies : 1;
        int totalPages = sheetCount * copyRounds;

        PdfDocument pdf = new PdfDocument();
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(out);
            int pageNo = 1;
            int done = 0;
            for (int round = 0; round < copyRounds; round++) {
                for (int sheet = 0; sheet < sheetCount; sheet++) {
                    int base = sheet * perSheet;
                    Geo g = geometry(doc, st, pages[base]);
                    PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                            Math.round(g.pageW), Math.round(g.pageH), pageNo++).create();
                    PdfDocument.Page page = pdf.startPage(info);
                    Canvas c = page.getCanvas();
                    c.drawColor(Color.WHITE);
                    if (perSheet == 1) {
                        drawContent(c, doc, st, g, pages[base], DPI_PRINT);
                    } else {
                        drawNUp(c, doc, st, g, pages, base, perSheet);
                    }
                    pdf.finishPage(page);
                    done++;
                    if (cb != null) {
                        cb.onProgress(done / (float) totalPages, "正在排版第 " + pageNo + " 页");
                    }
                }
            }
            pdf.writeTo(fos);
            return done;
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
            }
            // 绘制中间抛异常时，当前页还没 finishPage，close() 会抛
            // "Current page not finished" 把真正的异常盖掉（排查时被误导过一次）。
            // 这里吞掉 close 的异常，让上层能看到根因。
            try {
                pdf.close();
            } catch (RuntimeException ignored) {
            }
        }
    }

    /**
     * 在一张纸上排 N 页内容（PPT 讲义打印）。
     *
     * <p>网格取「最接近方形的排布」：1×1、2×1、2×2、3×2、3×2/2×3…，
     * 每格按比例适配并居中，格与格之间留 8pt 间距，四周留 12pt，
     * 让每页幻灯片之间有清晰的分隔（不画边框，避免和内容混在一起）。
     */
    private static void drawNUp(Canvas canvas, PrintDoc doc, PrintSettings st, Geo g,
                                int[] pages, int base, int perSheet) {
        int cols, rows;
        switch (perSheet) {
            case 2:
                cols = 2;
                rows = 1;
                break;
            case 4:
                cols = 2;
                rows = 2;
                break;
            case 6:
                cols = 3;
                rows = 2;
                break;
            default:
                cols = 1;
                rows = 1;
                break;
        }
        float pad = 12f;
        float gap = 8f;
        float cellW = (g.pageW - 2 * pad - (cols - 1) * gap) / cols;
        float cellH = (g.pageH - 2 * pad - (rows - 1) * gap) / rows;

        for (int i = 0; i < perSheet; i++) {
            int idx = base + i;
            if (idx >= pages.length) break;
            int col = i % cols;
            int row = i / cols;
            float left = pad + col * (cellW + gap);
            float top = pad + row * (cellH + gap);
            RectF cell = new RectF(left, top, left + cellW, top + cellH);

            float sw = Math.max(1f, doc.pageWidthPt(pages[idx]));
            float sh = Math.max(1f, doc.pageHeightPt(pages[idx]));
            // N-up 时不叠加用户边距：每格本身就是内容区，格间距已经起到分隔作用
            float scale = Math.min(cell.width() / sw, cell.height() / sh);
            float dw = sw * scale;
            float dh = sh * scale;
            RectF dest = new RectF(
                    cell.left + (cell.width() - dw) / 2f,
                    cell.top + (cell.height() - dh) / 2f,
                    cell.left + (cell.width() + dw) / 2f,
                    cell.top + (cell.height() + dh) / 2f);
            doc.drawPage(pages[idx], canvas, dest, DPI_PRINT);
        }
    }

    public static Bitmap renderPreview(PrintDoc doc, PrintSettings st, int index, int targetWidthPx) {
        Geo g = geometry(doc, st, index);
        if (doc.isReflowable()) {
            doc.configure(g.contentW, g.contentH);
            g = geometry(doc, st, index);
        }
        float scale = targetWidthPx / g.pageW;
        int w = Math.max(1, targetWidthPx);
        int h = Math.max(1, Math.round(g.pageH * scale));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        c.scale(scale, scale);
        drawContent(c, doc, st, g, index, Math.round(72 * scale * 1.4f));
        return bmp;
    }

    public static Bitmap renderCover(PrintDoc doc, PrintSettings st, int targetWidthPx) {
        return renderPreview(doc, st, 0, targetWidthPx);
    }
}
