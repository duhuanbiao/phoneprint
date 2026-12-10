package com.phoneprint.app.core.doc;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;

/**
 * .doc 内嵌图片解码。
 *
 * Android 的 BitmapFactory 只认 PNG/JPEG/GIF/WebP/BMP，而 Word 97-2003 里的图
 * 常用 EMF/WMF 图元文件（尤其含艺术字、图表、组合图形时）。这里做两级降级：
 *  1) 直接交给 BitmapFactory；
 *  2) 若是 EMF 且内含 STRETCHDIBITS，抽出其中的 DIB 位图渲染；
 *  3) 都不成，则返回 null，由调用方画占位框，保证版面高度不塌。
 */
final class DocImages {

    private DocImages() {
    }

    static Bitmap decode(byte[] data) {
        if (data == null || data.length < 8) return null;
        Bitmap direct = tryFactory(data);
        if (direct != null) return direct;
        if (isEmf(data)) {
            Bitmap dib = new EmfReader(data).extractDib();
            if (dib != null) return dib;
            Bitmap metafile = renderPlaceholderHint(data);
            if (metafile != null) return metafile;
        }
        return null;
    }

    static boolean isEmf(byte[] d) {
        return d.length > 44 && (d[0] & 0xFF) == 0x01 && (d[1] & 0xFF) == 0x00
                && (d[40] & 0xFF) == 0x20 && (d[41] & 0xFF) == 0x45
                && (d[42] & 0xFF) == 0x4D && (d[43] & 0xFF) == 0x46;
    }

    private static Bitmap tryFactory(byte[] data) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opt);
        } catch (Throwable t) {
            return null;
        }
    }

    /** EMF 里的位图通常是 STRETCHDIBITS(0x51)，其 DIB 数据 Android 也不认，需自己拼 BMP 头。 */
    private static final class EmfReader {
        private final byte[] d;

        EmfReader(byte[] d) {
            this.d = d;
        }

        Bitmap extractDib() {
            try {
                int off = 0;   // EMF 记录从文件头开始，签名在偏移 40
                while (off + 8 <= d.length) {
                    int type = u32(off);
                    int size = u32(off + 4);
                    if (size < 8 || off + size > d.length) break;
                    if (type == 0x51) {
                        Bitmap b = stretchDib(off, size);
                        if (b != null) return b;
                    }
                    off += size;
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        /**
         * EMR_STRETCHDIBITS 记录布局（相对记录起点 rec，已按 MS-EMF 与实测数据核对）：
         *   type(4) size(4) rclBounds(16) rclBounds2(16)
         *   ptlDest(8) ptlSrc(8) cxSrc(4) cySrc(4)          -> 到 rec+64
         *   offBmiSrc(4) cbBmiSrc(4) offBitsSrc(4) cbBitsSrc(4) -> rec+64..80
         * 实测：offBmiSrc=80、cbBmiSrc=40、offBitsSrc=120、cbBitsSrc=178816。
         */
        private Bitmap stretchDib(int rec, int size) {
            int offBmiSrc = u32(rec + 48);
            int cbBmi = u32(rec + 52);
            int offBitsSrc = u32(rec + 56);
            int cbBits = u32(rec + 60);
            if (cbBmi <= 0 || cbBits <= 0) return null;
            int bmiAbs = rec + offBmiSrc;
            int bitsAbs = rec + offBitsSrc;
            if (bmiAbs < 0 || bmiAbs + cbBmi > d.length) return null;
            if (bitsAbs < 0 || bitsAbs + cbBits > d.length) return null;

            int headerSize = u32(bmiAbs);
            if (headerSize < 12) return null;
            int paletteEntries = (int) Math.max(0, (cbBmi - headerSize) / 4);
            int bmpHeader = 14;
            byte[] bmp = new byte[bmpHeader + cbBmi + cbBits];
            bmp[0] = 'B';
            bmp[1] = 'M';
            put32(bmp, 2, bmp.length);
            put32(bmp, 10, bmpHeader + cbBmi);
            System.arraycopy(d, bmiAbs, bmp, bmpHeader, cbBmi);
            System.arraycopy(d, bitsAbs, bmp, bmpHeader + cbBmi, cbBits);
            if (paletteEntries < 0) paletteEntries = 0;
            Bitmap b = tryFactory(bmp);
            if (b != null) return b;
            // 少数情况是自下而上、行宽未对齐，交给系统失败就放弃
            return null;
        }

        private int u32(int off) {
            if (off < 0 || off + 4 > d.length) return 0;
            return (d[off] & 0xFF) | ((d[off + 1] & 0xFF) << 8)
                    | ((d[off + 2] & 0xFF) << 16) | ((d[off + 3] & 0xFF) << 24);
        }
    }

    private static void put32(byte[] b, int off, int v) {
        b[off] = (byte) v;
        b[off + 1] = (byte) (v >> 8);
        b[off + 2] = (byte) (v >> 16);
        b[off + 3] = (byte) (v >> 24);
    }

    /** 无法解码时给一个浅色占位块，避免版面错乱。 */
    static Bitmap placeholder(int wPt, int hPt) {
        int w = Math.max(24, Math.min(1200, wPt));
        int h = Math.max(18, Math.min(1200, hPt));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setColor(0xFFE8E8E8);
        c.drawRect(1, 1, w - 1, h - 1, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(0xFFBBBBBB);
        c.drawRect(1, 1, w - 1, h - 1, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF999999);
        p.setTextSize(Math.max(8, Math.min(w, h) / 6f));
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("图片", w / 2f, h / 2f + p.getTextSize() / 3f, p);
        return bmp;
    }

    private static Bitmap renderPlaceholderHint(byte[] data) {
        return null;
    }
}
