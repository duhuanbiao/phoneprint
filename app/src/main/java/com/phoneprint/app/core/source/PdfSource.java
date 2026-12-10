package com.phoneprint.app.core.source;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.phoneprint.app.core.PrintDoc;

import java.io.IOException;

/** 直接读取系统 PDF 并逐页光栅化。 */
public class PdfSource extends PrintDoc {

    private final ParcelFileDescriptor pfd;
    private final PdfRenderer renderer;
    private final String title;
    private final Object lock = new Object();

    public PdfSource(Context context, Uri uri, String title) throws IOException {
        this.title = title;
        pfd = context.getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) throw new IOException("无法打开文件");
        try {
            renderer = new PdfRenderer(pfd);
        } catch (SecurityException e) {
            throw new IOException("这个 PDF 有打开密码，请先解除密码再打印");
        }
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public int pageCount() {
        synchronized (lock) {
            return renderer.getPageCount();
        }
    }

    @Override
    public float pageWidthPt(int index) {
        synchronized (lock) {
            PdfRenderer.Page page = null;
            try {
                page = renderer.openPage(index);
                return page.getWidth();
            } catch (Exception e) {
                return 595;
            } finally {
                if (page != null) page.close();
            }
        }
    }

    @Override
    public float pageHeightPt(int index) {
        synchronized (lock) {
            PdfRenderer.Page page = null;
            try {
                page = renderer.openPage(index);
                return page.getHeight();
            } catch (Exception e) {
                return 842;
            } finally {
                if (page != null) page.close();
            }
        }
    }

    /**
     * 分条光栅化：保持目标 dpi 的清晰度，同时把峰值内存限制在单条位图内。
     * 之前的整页位图在 600dpi A4 下需要 ~139MB，低端机必定 OOM。
     */
    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        synchronized (lock) {
            PdfRenderer.Page page = null;
            try {
                page = renderer.openPage(index);
                float scale = Math.max(1f, dpi / 72f);
                int fullW = Math.max(1, Math.min(9000, Math.round(page.getWidth() * scale)));
                int fullH = Math.max(1, Math.min(12000, Math.round(page.getHeight() * scale)));
                int tileH = Math.max(64, Math.min(1024, fullH));

                Matrix matrix = new Matrix();
                matrix.setScale(fullW / (float) page.getWidth(), fullH / (float) page.getHeight());

                int top = 0;
                while (top < fullH) {
                    int h = Math.min(tileH, fullH - top);
                    Bitmap tile = Bitmap.createBitmap(fullW, h, Bitmap.Config.ARGB_8888);
                    tile.eraseColor(0xFFFFFFFF);
                    Matrix m = new Matrix(matrix);
                    m.postTranslate(0, -top);
                    page.render(tile, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);

                    RectF target = new RectF(
                            dest.left,
                            dest.top + dest.height() * (top / (float) fullH),
                            dest.right,
                            dest.top + dest.height() * ((top + h) / (float) fullH));
                    canvas.drawBitmap(tile, null, target, null);
                    tile.recycle();
                    top += h;
                }
            } catch (Throwable e) {
                // 之前这里把异常整个吞掉，结果是一整页白纸被当成“打印成功”发出去
                throw new IllegalStateException("PDF 第 " + (index + 1) + " 页渲染失败：" + e, e);
            } finally {
                if (page != null) page.close();
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            try {
                renderer.close();
            } catch (Exception ignored) {
            }
            try {
                pfd.close();
            } catch (Exception ignored) {
            }
        }
    }
}
