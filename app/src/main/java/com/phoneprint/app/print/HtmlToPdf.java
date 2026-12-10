package com.phoneprint.app.print;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 把网页渲染成 PDF：离屏放一个 A4 宽度的 WebView，按内容真实高度布局，
 * 再逐页切片写入 PDF。不依赖打印框架，样式与浏览器一致。
 */
public final class HtmlToPdf {

    public interface Callback {
        void onDone(File file, Exception error);
    }

    private static final int PAGE_W_PT = 595;
    private static final int PAGE_H_PT = 842;
    private static final int RENDER_WIDTH_PX = 1240;
    private static final int MAX_LAYOUT_HEIGHT = 16000;

    private HtmlToPdf() {
    }

    public static void convert(final Activity activity, final String data, final boolean isUrl,
                               final File outFile, final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        final FrameLayout holder = new FrameLayout(activity);
        holder.setAlpha(0f);
        holder.setClickable(false);
        holder.setFocusable(false);
        final WebView web = new WebView(activity);
        holder.addView(web, new FrameLayout.LayoutParams(RENDER_WIDTH_PX, 2400));
        ViewGroup root = activity.findViewById(android.R.id.content);
        FrameLayout.LayoutParams holderLp = new FrameLayout.LayoutParams(RENDER_WIDTH_PX, 2400);
        holderLp.leftMargin = -RENDER_WIDTH_PX - 50;
        root.addView(holder, holderLp);

        final boolean[] finished = new boolean[]{false};
        final Runnable timeout = () -> {
            if (finished[0]) return;
            finished[0] = true;
            cleanup(root, holder, web);
            callback.onDone(null, new Exception("网页加载超时，请检查网络后重试"));
        };
        main.postDelayed(timeout, 45000);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setDefaultTextEncodingName("UTF-8");
        if (Build.VERSION.SDK_INT >= 21) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        web.setBackgroundColor(Color.WHITE);

        final float density = activity.getResources().getDisplayMetrics().density;
        final float cssWidth = 794f;
        final float initialScale = Math.max(1f, 100f * RENDER_WIDTH_PX / (cssWidth * density));
        web.setInitialScale(Math.round(initialScale));

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (finished[0]) return;
                finished[0] = true;
                main.removeCallbacks(timeout);
                view.postDelayed(() -> measureAndRender(activity, view, outFile, callback,
                        root, holder, density, initialScale), 500);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }
        });

        if (isUrl) {
            String url = data;
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
            web.loadUrl(url);
        } else {
            web.loadDataWithBaseURL(null, data, "text/html", "UTF-8", null);
        }
    }

    private static void measureAndRender(final Activity activity, final WebView web, final File outFile,
                                         final Callback callback, final ViewGroup root,
                                         final FrameLayout holder, final float density,
                                         final float initialScale) {
        final String js = "(function(){var b=document.body,e=document.documentElement;"
                + "return Math.max(b?b.scrollHeight:0,e.scrollHeight,e.offsetHeight);})()";
        web.evaluateJavascript(js, value -> {
            int cssHeight = 0;
            try {
                cssHeight = (int) Float.parseFloat(value.replace("\"", "").trim());
            } catch (Exception ignored) {
            }
            if (cssHeight <= 0) cssHeight = 1123;
            float scale = initialScale / 100f;
            int contentPx = Math.round(cssHeight * density * scale);
            int sliceH = Math.round(RENDER_WIDTH_PX * PAGE_H_PT / (float) PAGE_W_PT);
            int needed = Math.max(1, (int) Math.ceil(contentPx / (float) sliceH));
            int layoutHeight = Math.min(Math.max(contentPx, sliceH), MAX_LAYOUT_HEIGHT);
            final int pages = Math.min(needed, (int) Math.ceil(layoutHeight / (float) sliceH));

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(RENDER_WIDTH_PX, layoutHeight);
            lp.leftMargin = -RENDER_WIDTH_PX - 50;
            holder.setLayoutParams(lp);
            web.setLayoutParams(new FrameLayout.LayoutParams(RENDER_WIDTH_PX, layoutHeight));

            final int sliceHeight = sliceH;
            web.postDelayed(() -> {
                try {
                    renderPages(web, outFile, pages, sliceHeight);
                    cleanup(root, holder, web);
                    callback.onDone(outFile, null);
                } catch (Exception e) {
                    cleanup(root, holder, web);
                    callback.onDone(null, e);
                }
            }, 400);
        });
    }

    private static void renderPages(WebView web, File outFile, int pages, int sliceHeight) throws Exception {
        PdfDocument pdf = new PdfDocument();
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(outFile);
            for (int i = 0; i < pages; i++) {
                Bitmap slice = Bitmap.createBitmap(RENDER_WIDTH_PX, sliceHeight, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(slice);
                c.drawColor(Color.WHITE);
                c.translate(0, -i * sliceHeight);
                web.draw(c);
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                        PAGE_W_PT, PAGE_H_PT, i + 1).create();
                PdfDocument.Page page = pdf.startPage(info);
                page.getCanvas().drawColor(Color.WHITE);
                page.getCanvas().drawBitmap(slice, null, new RectF(0, 0, PAGE_W_PT, PAGE_H_PT), null);
                pdf.finishPage(page);
                slice.recycle();
            }
            pdf.writeTo(fos);
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Exception ignored) {
                }
            }
            pdf.close();
        }
    }

    private static void cleanup(ViewGroup root, FrameLayout holder, WebView web) {
        try {
            web.stopLoading();
            web.loadUrl("about:blank");
            web.destroy();
        } catch (Exception ignored) {
        }
        try {
            root.removeView(holder);
        } catch (Exception ignored) {
        }
    }
}
