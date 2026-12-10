package com.phoneprint.app.core;

import android.graphics.Canvas;
import android.graphics.RectF;

import java.io.Closeable;

/**
 * 一份待打印文档的统一抽象。所有来源（PDF / 图片 / 文本 / 网页 / Office）
 * 都转换成分页的、可以按目标矩形绘制的内容。
 */
public abstract class PrintDoc implements Closeable {

    private float configuredWidth;
    private float configuredHeight;

    public abstract String title();

    public abstract int pageCount();

    /** 源页面尺寸，单位点。 */
    public abstract float pageWidthPt(int index);

    public abstract float pageHeightPt(int index);

    /**
     * 把第 index 页绘制到 canvas 上给定的目标矩形内。
     * canvas 坐标系为 PDF 点；dpi 仅用于光栅来源选择渲染分辨率。
     */
    public abstract void drawPage(int index, Canvas canvas, RectF dest, int dpi);

    /** 在内容区之外绘制页眉页脚等装饰（不受内容区裁剪影响）。 */
    public void drawDecorations(int index, Canvas canvas, RectF dest, int dpi) {
    }

    /** 排版前告知可用内容区尺寸（点），可变版式来源据此重新分页。 */
    public void configure(float contentWidthPt, float contentHeightPt) {
        configuredWidth = contentWidthPt;
        configuredHeight = contentHeightPt;
    }

    protected float configuredWidth() {
        return configuredWidth;
    }

    protected float configuredHeight() {
        return configuredHeight;
    }

    /** 可变版式的来源返回 true，分页结果依赖纸张尺寸。 */
    public boolean isReflowable() {
        return false;
    }

    /**
     * 文档自带的页边距（左、上、右、下，单位点）。
     * 返回 null 表示没有自己的版式，应使用打印设置里的边距。
     * Word 这类文档的页边距是排版的一部分，必须保留，否则每行字数和换行位置都会变。
     */
    public float[] ownMargins() {
        return null;
    }

    @Override
    public void close() {
    }

    protected static void drawBitmapIn(Canvas canvas, android.graphics.Bitmap bmp, RectF dest) {
        if (bmp == null) return;
        canvas.drawBitmap(bmp, null, dest, null);
    }

    protected static float clamp(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }
}
