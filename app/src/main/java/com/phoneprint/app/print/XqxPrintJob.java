package com.phoneprint.app.print;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;

import com.phoneprint.app.core.PaperSize;
import com.phoneprint.app.core.PdfComposer;
import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.PrintSettings;

import java.io.BufferedOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 走 RAW 9100（JetDirect）打印：手机端把页面渲染成 1bpp 位图，
 * 用 XQX 编码器生成位流，直接推到打印机的 9100 端口。
 *
 * 适用于 HP LaserJet M1132/M1136 这类"基于主机"的机型：
 * 打印机不认 PDF/PCL，必须由客户端完成渲染与编码。
 */
public final class XqxPrintJob {

    public interface Callback {
        void onStage(String message, float fraction);
    }

    /** 优先尝试高分辨率，内存不够时逐级回退 */
    private static final int[] DPI_CANDIDATES = {600, 450, 300};

    /**
     * 4x4 Bayer 有序抖动阈值矩阵（已映射到 0..255）。
     * 原矩阵取值 0..15，按 (v + 0.5) * 255 / 16 换算成灰度阈值。
     * 抖动把抗锯齿的灰度用网点密度表达，避免硬边让笔画显得又实又粗。
     */
    private static final int[][] BAYER4 = {
            {  8, 135,  40, 167},
            {199,  72, 231, 104},
            { 56, 183,  24, 151},
            {247, 120, 215,  88},
    };

    private XqxPrintJob() {
    }

    public static int print(Context context, Printer printer, PrintDoc doc, PrintSettings settings,
                            String jobName, Callback callback) throws Exception {
        final boolean zjs = printer.rawDriver == Printer.DRIVER_ZJS;
        if (zjs ? !ZjsEncoder.available() : !XqxEncoder.available()) {
            throw new Exception("打印驱动未加载（可能是 ABI 不匹配）");
        }

        // 可重排内容（Word/文本/表格）必须先按实际纸张内容区重新排版。
        // 漏掉这一步就会沿用默认排版宽度，和出图宽度对不上，右边被裁掉。
        com.phoneprint.app.core.PdfComposer.Geo firstGeo =
                com.phoneprint.app.core.PdfComposer.geometry(doc, settings, 0, true);
        if (doc.isReflowable()) {
            doc.configure(firstGeo.contentW, firstGeo.contentH);
        }

        int[] pages = settings.resolvePages(doc.pageCount());
        if (pages.length == 0) throw new Exception("打印范围为空，请检查页码");

        PaperSize paper = settings.paper();
        int paperCode = paper.xqxCode;

        callback.onStage("正在连接 " + printer.host + ":" + printer.port + "…", 0.02f);

        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(printer.host, printer.port), 8000);
            socket.setSoTimeout(30000);
            socket.setTcpNoDelay(true);
            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 16384);

            byte[] header = zjs ? ZjsEncoder.docHeader() : XqxEncoder.docHeader();
            if (header == null) throw new Exception("生成打印头失败");
            out.write(header);

            for (int i = 0; i < pages.length; i++) {
                int pageIndex = pages[i];
                int dpi = DPI_CANDIDATES[0];
                Raster raster = null;
                for (int candidate : DPI_CANDIDATES) {
                    try {
                        raster = rasterize(doc, settings, pageIndex, candidate);
                        dpi = candidate;
                        break;
                    } catch (OutOfMemoryError oom) {
                        callback.onStage("内存不足，降低到 " + candidate + " dpi 重试…", 0.1f);
                    } catch (RuntimeException e) {
                        throw new Exception("第 " + (i + 1) + " 页渲染失败：" + e, e);
                    }
                }
                if (raster == null) throw new Exception("页面渲染失败：内存不足");

                // 整页一个黑点都没有，说明内容根本没画上去（图片/PDF 读取失败之类）。
                // 以前这种情况会静默打印一张白纸还提示“成功”，现在直接报错说清原因。
                int darkBits = 0;
                for (byte b : raster.bits) darkBits += Integer.bitCount(b & 0xFF);
                if (darkBits == 0) {
                    raster.release();
                    throw new Exception("第 " + (i + 1) + " 页是空白的，内容没能渲染出来。"
                            + "如果是图片或 PDF，请重新选择一次文件（读取授权可能已失效）。");
                }

                callback.onStage("正在压缩第 " + (i + 1) + "/" + pages.length + " 页（"
                        + dpi + " dpi）…", 0.1f + 0.75f * i / pages.length);

                byte[] pageData = zjs
                        ? ZjsEncoder.page(raster.bits, raster.width, raster.height,
                                dpi, paperCode, settings.copies)
                        : XqxEncoder.page(raster.bits, raster.width, raster.height,
                                dpi, paperCode, settings.copies);
                if (pageData == null) throw new Exception("XQX 编码失败");

                out.write(pageData);
                out.flush();
                raster.release();

                callback.onStage("已发送第 " + (i + 1) + "/" + pages.length + " 页",
                        0.1f + 0.75f * (i + 1) / pages.length);
            }

            byte[] footer = zjs ? ZjsEncoder.docFooter() : XqxEncoder.docFooter();
            if (footer != null) out.write(footer);
            out.flush();

            // 收尾必须干净：打印机（经 p910nd 透传）会回 USTATUS 状态帧，如果只写不读，
            // 接收缓冲区里的数据会让 close() 变成 RST，打印机可能丢掉刚收到的 END_DOC，
            // 整个任务被判为不完整而不出纸。先半关闭写端，再把回包读干净。
            try {
                socket.shutdownOutput();
            } catch (Exception ignored) {
            }
            drain(socket);
            out.close();
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        callback.onStage("打印数据已发送", 0.95f);
        return pages.length;
    }

    /** 把打印机回包读干净，避免 close() 因未读数据变成 RST。 */
    private static void drain(Socket socket) {
        try {
            socket.setSoTimeout(1200);
            java.io.InputStream in = socket.getInputStream();
            byte[] buf = new byte[1024];
            int idle = 0;
            while (idle < 3) {
                int n = in.read(buf);
                if (n < 0) break;
                idle = 0;
            }
        } catch (Exception ignored) {
        }
    }

    private static class Raster {
        byte[] bits;
        int width;
        int height;

        void release() {
            bits = null;
        }
    }

    /** 把页面渲染成 1bpp 位图（1 = 黑，MSB 在左） */
    private static Raster rasterize(PrintDoc doc, PrintSettings settings, int pageIndex, int dpi)
            throws Exception {
        // RAW 位流无法让打印机旋转版面，纸张物理方向固定为纵向
        PdfComposer.Geo geo = PdfComposer.geometry(doc, settings, pageIndex, true);
        float k = dpi / 72f;
        int w = Math.max(1, Math.round(geo.pageW * k));
        int h = Math.max(1, Math.round(geo.pageH * k));

        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.WHITE);
            canvas.scale(k, k);
            PdfComposer.drawContent(canvas, doc, settings, geo, pageIndex, dpi);

            int bpl = (w + 7) / 8;
            byte[] bits = new byte[bpl * h];
            int[] row = new int[w];
            // 二值化：4x4 Bayer 有序抖动。
            // 单纯阈值化会把抗锯齿的灰边一刀切成硬边，笔画边缘变实、整体显粗；
            // 抖动把灰度用网点密度表达，边缘保留轻微的“虚”，观感更接近屏幕上看到的字。
            // 600dpi 下网点远小于人眼分辨极限，正常阅读距离看不出麻点。
            for (int y = 0; y < h; y++) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1);
                int base = y * bpl;
                int[] bayerRow = BAYER4[y & 3];
                for (int x = 0; x < w; x++) {
                    int c = row[x];
                    int lum = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 151 + (c & 0xFF) * 28) >> 8;
                    // Bayer 阈值构成规则网点：同一灰度在相邻像素会分别判黑/判白，
                    // 用密度表达明暗，从而保住抗锯齿带来的边缘过渡。
                    if (lum < bayerRow[x & 3]) {
                        bits[base + (x >> 3)] |= (byte) (0x80 >> (x & 7));
                    }
                }
            }
            Raster raster = new Raster();
            raster.bits = bits;
            raster.width = w;
            raster.height = h;
            return raster;
        } finally {
            bitmap.recycle();
        }
    }

    /** 供调试：渲染一页并返回尺寸信息 */
    public static String describe(PrintDoc doc, PrintSettings settings, int pageIndex) {
        PdfComposer.Geo geo = PdfComposer.geometry(doc, settings, pageIndex, true);
        float k = 600 / 72f;
        int w = Math.round(geo.pageW * k);
        int h = Math.round(geo.pageH * k);
        return w + "x" + h + " px @" + 600 + "dpi, rotate=" + geo.rotate;
    }
}
