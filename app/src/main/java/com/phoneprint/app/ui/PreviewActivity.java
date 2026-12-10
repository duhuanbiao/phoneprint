package com.phoneprint.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.phoneprint.app.R;
import com.phoneprint.app.core.PaperSize;
import com.phoneprint.app.core.PdfComposer;
import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.PrintSettings;
import com.phoneprint.app.core.source.CompositeSource;
import com.phoneprint.app.core.source.PdfSource;
import com.phoneprint.app.core.source.SourceLoader;
import com.phoneprint.app.core.source.TextSource;
import com.phoneprint.app.print.HtmlToPdf;
import com.phoneprint.app.print.PdfExport;
import com.phoneprint.app.print.PrintJobRecord;
import com.phoneprint.app.print.PrintTask;
import com.phoneprint.app.print.Printer;
import com.phoneprint.app.print.PrinterStore;
import com.phoneprint.app.print.SystemPrint;
import com.phoneprint.app.util.Bg;
import com.phoneprint.app.util.Prefs;
import com.phoneprint.app.util.Ui;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 统一的文档预览与打印页面，承接所有内容来源。 */
public class PreviewActivity extends Activity {

    public static final String EXTRA_KIND = "kind";
    public static final String EXTRA_URIS = "uris";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_URL = "url";

    private static final String KIND_URIS = "uris";
    private static final String KIND_TEXT = "text";
    private static final String KIND_URL = "url";

    public static void openUris(Activity activity, ArrayList<String> uris) {
        Intent intent = new Intent(activity, PreviewActivity.class);
        intent.putExtra(EXTRA_KIND, KIND_URIS);
        intent.putStringArrayListExtra(EXTRA_URIS, uris);
        activity.startActivity(intent);
    }




    public static void openText(Activity activity, String title, String text) {
        Intent intent = new Intent(activity, PreviewActivity.class);
        intent.putExtra(EXTRA_KIND, KIND_TEXT);
        intent.putExtra(EXTRA_TITLE, title);
        intent.putExtra(EXTRA_TEXT, text);
        activity.startActivity(intent);
    }

    public static void openUrl(Activity activity, String url) {
        Intent intent = new Intent(activity, PreviewActivity.class);
        intent.putExtra(EXTRA_KIND, KIND_URL);
        intent.putExtra(EXTRA_URL, url);
        intent.putExtra(EXTRA_TITLE, url);
        activity.startActivity(intent);
    }

    private PrintDoc doc;
    private PrintSettings settings;
    private PrinterStore printerStore;
    private Printer printer;
    private int page = 0;
    private int pageCount = 1;
    private boolean busy = false;
    private String docTitle = "文档";

    private ImageView pageImage;
    private View loadingBox;
    private ProgressBar loadingBar;
    private TextView loadingText;
    private TextView titleView;
    private TextView infoView;
    private TextView pageLabel;
    private TextView pageNav;
    private TextView printerNameView;
    private View printerDot;

    private float zoom = 1f;
    private float offsetX = 0f;
    private float offsetY = 0f;
    private ScaleGestureDetector scaleDetector;
    private GestureDetector tapDetector;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_preview);
        Ui.lightStatusBar(this);
        printerStore = new PrinterStore(this);
        settings = Prefs.defaults(this);

        pageImage = findViewById(R.id.pageImage);
        loadingBox = findViewById(R.id.loadingBox);
        loadingBar = findViewById(R.id.loadingBar);
        loadingText = findViewById(R.id.loadingText);
        titleView = findViewById(R.id.docTitle);
        infoView = findViewById(R.id.docInfo);
        pageLabel = findViewById(R.id.pageLabel);
        pageNav = findViewById(R.id.pageNav);
        printerNameView = findViewById(R.id.printerName);
        printerDot = findViewById(R.id.dot);

        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.prevBtn).setOnClickListener(v -> gotoPage(page - 1));
        findViewById(R.id.nextBtn).setOnClickListener(v -> gotoPage(page + 1));
        findViewById(R.id.printerChip).setOnClickListener(v ->
                startActivity(new Intent(this, PrinterActivity.class)));
        findViewById(R.id.optionsBtn).setOnClickListener(v -> showOptions());
        findViewById(R.id.printBtn).setOnClickListener(v -> startPrint());
        findViewById(R.id.moreBtn).setOnClickListener(v -> showActions());
        findViewById(R.id.pageLabel).setOnClickListener(v -> showPageJump());
        findViewById(R.id.pageNav).setOnClickListener(v -> showPageJump());

        setupZoom();
        loadDocument();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPrinter();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (doc != null) {
            try {
                doc.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------- 加载 ----------------

    private void loadDocument() {
        loadingBox.setVisibility(View.VISIBLE);
        loadingBar.setVisibility(View.VISIBLE);
        loadingText.setText("正在解析文档…");
        final String kind = getIntent().getStringExtra(EXTRA_KIND);
        final String titleExtra = getIntent().getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(titleExtra)) docTitle = titleExtra;

        Bg.run(() -> createDoc(kind), (value, error) -> {
            loadingBox.setVisibility(View.GONE);
            if (error != null) {
                showResult(false, "无法打开文档", readable(error), "返回", this::finish, null, null);
                return;
            }
            doc = value;
            docTitle = doc.title() == null ? "文档" : doc.title();
            // 先按实际内容区排版，再取页数，避免可变版式文档页数不准
            PdfComposer.Geo geo = PdfComposer.geometry(doc, settings, 0);
            doc.configure(geo.contentW, geo.contentH);
            pageCount = Math.max(1, doc.pageCount());
            page = 0;
            titleView.setText(docTitle);
            updatePageUi();
            renderPage();
        });
    }

    private PrintDoc createDoc(String kind) throws Exception {
        if (KIND_TEXT.equals(kind)) {
            String text = getIntent().getStringExtra(EXTRA_TEXT);
            return new TextSource(docTitle, text == null ? "" : text);
        }
        if (KIND_URL.equals(kind)) {
            String url = getIntent().getStringExtra(EXTRA_URL);
            File pdf = convertHtml(url, true);
            return new PdfSource(this, Uri.fromFile(pdf), docTitle);
        }
        ArrayList<String> uris = getIntent().getStringArrayListExtra(EXTRA_URIS);
        if (uris == null || uris.isEmpty()) throw new Exception("没有可打印的内容");

        List<PrintDoc> docs = new ArrayList<>();
        for (String value : uris) {
            Uri uri = Uri.parse(value);
            String name = SourceLoader.displayName(this, uri);
            if (SourceLoader.isHtml(this, uri)) {
                String html = SourceLoader.readText(this, uri);
                File pdf = convertHtml(html, false);
                docs.add(new PdfSource(this, Uri.fromFile(pdf), name));
            } else {
                String mime = SourceLoader.mimeOf(this, uri);
                docs.add(SourceLoader.load(this, uri, name, mime));
            }
            if (docs.size() == 1) docTitle = name;
        }
        if (docs.isEmpty()) throw new Exception("没有可打印的内容");
        if (docs.size() == 1) return docs.get(0);
        return new CompositeSource(docTitle + " 等 " + docs.size() + " 项", docs);
    }

    private File convertHtml(final String data, final boolean isUrl) throws Exception {
        final File out = new File(getCacheDir(), "web_" + System.currentTimeMillis() + ".pdf");
        final CountDownLatch latch = new CountDownLatch(1);
        final Exception[] error = new Exception[1];
        runOnUiThread(() -> HtmlToPdf.convert(this, data, isUrl, out, (file, e) -> {
            error[0] = e;
            latch.countDown();
        }));
        if (!latch.await(70, TimeUnit.SECONDS)) throw new Exception("网页渲染超时");
        if (error[0] != null) throw error[0];
        if (!out.exists() || out.length() == 0) throw new Exception("网页内容为空");
        return out;
    }

    private static String readable(Exception error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) return "未知错误";
        return message;
    }

    // ---------------- 预览 ----------------

    private void updatePageUi() {
        pageLabel.setText((page + 1) + " / " + pageCount);
        pageNav.setText("第 " + (page + 1) + " 页 / 共 " + pageCount + " 页");
        StringBuilder info = new StringBuilder();
        info.append(pageCount).append(" 页 · ")
                .append(settings.paper().label.split(" ")[0]).append(" · ");
        if (settings.orientation != PrintSettings.ORIENT_AUTO) {
            info.append(settings.orientationLabel()).append(" · ");
        }
        info.append(settings.scaleLabel());
        if (settings.range != null && !settings.range.trim().isEmpty()) {
            info.append(" · 第 ").append(settings.range.trim()).append(" 页");
        }
        if (settings.copies > 1) info.append(" · ").append(settings.copies).append(" 份");
        infoView.setText(info.toString());
        boolean multi = pageCount > 1;
        findViewById(R.id.prevBtn).setEnabled(page > 0);
        findViewById(R.id.nextBtn).setEnabled(page < pageCount - 1);
        findViewById(R.id.prevBtn).setAlpha(page > 0 ? 1f : 0.35f);
        findViewById(R.id.nextBtn).setAlpha(page < pageCount - 1 ? 1f : 0.35f);
        findViewById(R.id.prevBtn).setVisibility(multi ? View.VISIBLE : View.INVISIBLE);
        findViewById(R.id.nextBtn).setVisibility(multi ? View.VISIBLE : View.INVISIBLE);
    }

    private void renderPage() {
        if (doc == null) return;
        final int index = page;
        final View area = findViewById(R.id.previewArea);
        final int availW = area.getWidth() - Ui.dp(this, 36);
        final int availH = area.getHeight() - Ui.dp(this, 36);
        if (availW <= 0 || availH <= 0) {
            area.post(this::renderPage);
            return;
        }
        final int width = Math.max(600, Math.min(1400, availW));
        pageImage.setAlpha(0.35f);
        Bg.run(() -> PdfComposer.renderPreview(doc, settings, index, width), (bmp, error) -> {
            if (error != null || bmp == null) {
                pageImage.setAlpha(1f);
                String reason = error == null ? "页面渲染为空" : readable(error);
                if (reason.contains("读取失败") || reason.contains("无法解码")
                        || reason.contains("Permission") || reason.contains("no access")) {
                    Ui.toast(this, "读不到这个文件，请重新选择一次：" + reason);
                } else {
                    Ui.toast(this, "预览失败：" + reason);
                }
                return;
            }
            // 按纸张真实比例设置控件尺寸，避免白色背景把留白误当成纸张
            float scale = Math.min(availW / (float) bmp.getWidth(), availH / (float) bmp.getHeight());
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    Math.max(1, Math.round(bmp.getWidth() * scale)),
                    Math.max(1, Math.round(bmp.getHeight() * scale)));
            lp.gravity = android.view.Gravity.CENTER;
            pageImage.setLayoutParams(lp);

            Bitmap old = (Bitmap) pageImage.getTag();
            pageImage.setImageBitmap(bmp);
            pageImage.setTag(bmp);
            if (old != null && old != bmp) {
                pageImage.postDelayed(() -> {
                    try {
                        old.recycle();
                    } catch (Exception ignored) {
                    }
                }, 400);
            }
            pageImage.animate().alpha(1f).setDuration(150).start();
            resetZoom();
        });
    }

    private void gotoPage(int target) {
        if (doc == null || target < 0 || target >= pageCount || target == page) return;
        page = target;
        updatePageUi();
        renderPage();
    }

    private void showPageJump() {
        if (pageCount <= 1) return;
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_text);
        TextView title = dialog.findViewById(R.id.title);
        TextView subtitle = dialog.findViewById(R.id.subtitle);
        final EditText input = dialog.findViewById(R.id.input);
        title.setText("跳转到页面");
        subtitle.setText("共 " + pageCount + " 页，输入页码后跳转。");
        input.setHint("页码");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHeight(Ui.dp(this, 56));
        input.setSingleLine(true);
        dialog.findViewById(R.id.cancelBtn).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.okBtn).setOnClickListener(v -> {
            try {
                int target = Integer.parseInt(input.getText().toString().trim());
                if (target >= 1 && target <= pageCount) {
                    dialog.dismiss();
                    gotoPage(target - 1);
                } else {
                    Ui.toast(this, "页码超出范围");
                }
            } catch (Exception e) {
                Ui.toast(this, "请输入数字");
            }
        });
        dialog.show();
    }

    private void setupZoom() {
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float next = zoom * detector.getScaleFactor();
                zoom = Math.max(1f, Math.min(4f, next));
                applyTransform();
                return true;
            }
        });
        tapDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoom = zoom > 1.2f ? 1f : 2.2f;
                applyTransform();
                return true;
            }
        });
        pageImage.setOnTouchListener((v, event) -> {
            scaleDetector.onTouchEvent(event);
            tapDetector.onTouchEvent(event);
            if (event.getAction() == MotionEvent.ACTION_UP && zoom > 1f) {
                offsetX += event.getX() - pageImage.getWidth() / 2f;
                offsetY += event.getY() - pageImage.getHeight() / 2f;
                clampOffsets();
                applyTransform();
            }
            return true;
        });
    }

    private void applyTransform() {
        pageImage.setScaleX(zoom);
        pageImage.setScaleY(zoom);
        pageImage.setTranslationX(offsetX);
        pageImage.setTranslationY(offsetY);
        findViewById(R.id.zoomBadge).setVisibility(zoom > 1.05f ? View.GONE : View.VISIBLE);
    }

    private void clampOffsets() {
        float maxX = pageImage.getWidth() * (zoom - 1f) / 2f;
        float maxY = pageImage.getHeight() * (zoom - 1f) / 2f;
        offsetX = Math.max(-maxX, Math.min(maxX, offsetX));
        offsetY = Math.max(-maxY, Math.min(maxY, offsetY));
    }

    private void resetZoom() {
        zoom = 1f;
        offsetX = 0f;
        offsetY = 0f;
        applyTransform();
    }

    // ---------------- 选项与打印 ----------------

    private void showOptions() {
        if (doc == null) {
            Ui.toast(this, "文档还在加载");
            return;
        }
        // 只有固定版式的来源才提供「每页张数」：Word/文本重排后已经填满纸面，
        // 再折叠会破坏排版；PPT/PDF/图片才有多页合一张的需求。
        boolean allowNUp = doc != null && !doc.isReflowable();
        new OptionsDialog(this, settings, pageCount, page, printerStore.current(), () -> {
            // 如果当前页不在打印范围内，跳到第一个被选中的页
            int[] selected = settings.resolvePages(pageCount);
            boolean contains = false;
            for (int p : selected) {
                if (p == page) {
                    contains = true;
                    break;
                }
            }
            if (!contains && selected.length > 0) page = selected[0];
            page = Math.min(page, Math.max(0, pageCount - 1));
            updatePageUi();
            renderPage();
        }, allowNUp).show();
    }

    private void refreshPrinter() {
        printer = printerStore.current();
        if (printer == null) {
            printerNameView.setText("选择打印机");
            Ui.setDot(printerDot, false);
        } else {
            printerNameView.setText(printer.displayName());
            Ui.setDot(printerDot, printer.online);
        }
    }

    private void startPrint() {
        if (doc == null) {
            Ui.toast(this, "文档还在加载");
            return;
        }
        if (busy) return;
        final Printer target = printerStore.current();
        if (target == null) {
            showResult(false, "还没有选择打印机", "先在同一 Wi-Fi 下找到打印机，或手动填写 IP 地址。",
                    "去选择", () -> startActivity(new Intent(this, PrinterActivity.class)), "取消", null);
            return;
        }
        busy = true;
        final Dialog progress = Ui.dialog(this, R.layout.dialog_progress);
        final ProgressBar bar = progress.findViewById(R.id.progressBar);
        final TextView message = progress.findViewById(R.id.progressMessage);
        final TextView percent = progress.findViewById(R.id.progressPercent);
        progress.setCancelable(false);
        progress.show();

        PrintTask.print(this, target, doc, settings, docTitle, new PrintTask.Callback() {
            @Override
            public void onStage(String text, float fraction) {
                message.setText(text);
                int value = Math.max(0, Math.min(100, Math.round(fraction * 100)));
                bar.setProgress(value);
                percent.setText(value + "%");
            }

            @Override
            public void onDone(boolean ok, String text, PrintJobRecord record) {
                busy = false;
                if (progress.isShowing()) progress.dismiss();
                if (ok) {
                    showResult(true, "已发送到打印机",
                            target.displayName() + "\n" + record.pages + " 页已提交，请到打印机取纸。",
                            "完成", null, "查看记录", () ->
                                    startActivity(new Intent(PreviewActivity.this, HistoryActivity.class)));
                } else {
                    String messageText = text == null ? "打印失败" : text;
                    boolean suggestSystem = messageText.contains("系统打印") || messageText.contains("不支持");
                    if (suggestSystem) {
                        showResult(false, "这台打印机需要驱动",
                                messageText + "\n\n可以改用 Android 系统打印服务，它会调用厂商驱动。",
                                "用系统打印", () -> systemPrint(), "取消", null);
                    } else {
                        showResult(false, "打印失败", messageText, "重试", PreviewActivity.this::startPrint, "关闭", null);
                    }
                }
            }
        });
    }

    private void showActions() {
        if (doc == null) {
            Ui.toast(this, "文档还在加载");
            return;
        }
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_actions);
        ((TextView) dialog.findViewById(R.id.action1Title)).setText("导出为 PDF");
        ((TextView) dialog.findViewById(R.id.action2Title)).setText("用系统打印服务");
        dialog.findViewById(R.id.actionExport).setOnClickListener(v -> {
            dialog.dismiss();
            exportPdf();
        });
        dialog.findViewById(R.id.actionSystem).setOnClickListener(v -> {
            dialog.dismiss();
            systemPrint();
        });
        dialog.findViewById(R.id.cancelAction).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void exportPdf() {
        final Dialog progress = progressDialog("正在生成 PDF…");
        Bg.run(() -> PdfExport.export(this, doc, settings, docTitle), (result, error) -> {
            dismiss(progress);
            if (error != null) {
                showResult(false, "导出失败", readable(error), "关闭", null, null, null);
            } else {
                showResult(true, "PDF 已保存", result.displayPath, "完成", null, null, null);
            }
        });
    }

    private void systemPrint() {
        final Dialog progress = progressDialog("正在生成 PDF…");
        Bg.run(() -> {
            File out = new File(getCacheDir(), "system_" + System.currentTimeMillis() + ".pdf");
            PdfComposer.build(doc, settings, out, null);
            return out;
        }, (file, error) -> {
            dismiss(progress);
            if (error != null) {
                showResult(false, "生成失败", readable(error), "关闭", null, null, null);
                return;
            }
            SystemPrint.print(this, file, docTitle, settings);
        });
    }

    private Dialog progressDialog(String message) {
        Dialog dialog = Ui.dialog(this, R.layout.dialog_progress);
        ProgressBar bar = dialog.findViewById(R.id.progressBar);
        bar.setIndeterminate(true);
        ((TextView) dialog.findViewById(R.id.progressMessage)).setText(message);
        dialog.findViewById(R.id.progressPercent).setVisibility(View.GONE);
        dialog.setCancelable(false);
        dialog.show();
        return dialog;
    }

    private void dismiss(Dialog dialog) {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }

    private void showResult(boolean ok, String title, String message, String primary,
                            Runnable primaryAction, String secondary, Runnable secondaryAction) {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_result);
        ImageView icon = dialog.findViewById(R.id.resultIcon);
        icon.setImageResource(ok ? R.drawable.ic_check : R.drawable.ic_warning);
        icon.setColorFilter(getResources().getColor(ok ? R.color.accent : R.color.warn));
        ((TextView) dialog.findViewById(R.id.resultTitle)).setText(title);
        ((TextView) dialog.findViewById(R.id.resultMessage)).setText(message);

        TextView primaryBtn = dialog.findViewById(R.id.primaryBtn);
        primaryBtn.setText(primary);
        primaryBtn.setOnClickListener(v -> {
            dialog.dismiss();
            if (primaryAction != null) primaryAction.run();
        });

        TextView secondaryBtn = dialog.findViewById(R.id.secondaryBtn);
        if (secondary != null) {
            secondaryBtn.setVisibility(View.VISIBLE);
            secondaryBtn.setText(secondary);
            secondaryBtn.setOnClickListener(v -> {
                dialog.dismiss();
                if (secondaryAction != null) secondaryAction.run();
            });
        } else {
            secondaryBtn.setVisibility(View.GONE);
        }
        dialog.show();
    }

    @Override
    public void onBackPressed() {
        if (zoom > 1.05f) {
            resetZoom();
            return;
        }
        super.onBackPressed();
    }
}
