package com.phoneprint.app.core.source;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;

import com.phoneprint.app.core.PrintDoc;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** 一张或多张图片，每张一页，按原始比例居中放置在纸张上。 */
public class ImageSource extends PrintDoc {

    private final Context context;
    private final List<Uri> uris;
    private final String title;
    private final float[] aspect;
    private static final float NOMINAL_W = 595f;

    public ImageSource(Context context, List<Uri> uris, String title) {
        this.context = context.getApplicationContext();
        this.uris = uris;
        this.title = title;
        this.aspect = new float[uris.size()];
        for (int i = 0; i < uris.size(); i++) aspect[i] = readAspect(uris.get(i));
    }

    private float readAspect(Uri uri) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            if (o.outWidth > 0 && o.outHeight > 0) return o.outWidth / (float) o.outHeight;
        } catch (Exception ignored) {
        }
        return 1f;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public int pageCount() {
        return uris.size();
    }

    @Override
    public float pageWidthPt(int index) {
        return NOMINAL_W;
    }

    @Override
    public float pageHeightPt(int index) {
        return NOMINAL_W * 842f / 595f;
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        Bitmap bmp = decode(uris.get(index), dest.width(), dest.height(), dpi);
        if (bmp == null) {
            // 绝不静默跳过：否则整页留白，用户看到的只是“打出来一张白纸”
            throw new IllegalStateException("图片读取失败，无法解码：" + uris.get(index));
        }
        float scale = Math.min(dest.width() / bmp.getWidth(), dest.height() / bmp.getHeight());
        float w = bmp.getWidth() * scale;
        float h = bmp.getHeight() * scale;
        RectF r = new RectF(dest.centerX() - w / 2f, dest.centerY() - h / 2f,
                dest.centerX() + w / 2f, dest.centerY() + h / 2f);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        canvas.drawBitmap(bmp, null, r, p);
        bmp.recycle();
    }

    /**
     * 打开输入流。file:// 直接走 FileInputStream——经 ContentResolver 打开
     * 在 Android 10+ 上会因分区存储被判 EACCES；content:// 则依赖调用方的读取授权。
     */
    private InputStream open(Uri uri) throws IOException {
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            String path = uri.getPath();
            if (path == null) throw new IOException("无效的文件路径");
            return new java.io.FileInputStream(new java.io.File(path));
        }
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("无法打开图片");
        return in;
    }

    private Bitmap decode(Uri uri, float wPt, float hPt, int dpi) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = open(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw new IOException("不是有效的图片（或文件已损坏）");
            }
            int target = Math.max(600, Math.min(3000, Math.round(wPt * dpi / 72f)));
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= target) sample *= 2;

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream in = open(uri)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        } catch (Throwable e) {
            android.util.Log.e("PhonePrint", "图片解码失败: " + uri, e);
            return null;
        }
    }

    @Override
    public void close() {
    }
}
