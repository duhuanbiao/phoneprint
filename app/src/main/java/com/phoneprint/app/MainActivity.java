package com.phoneprint.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.phoneprint.app.print.PrintJobRecord;
import com.phoneprint.app.print.Printer;
import com.phoneprint.app.print.PrinterStore;
import com.phoneprint.app.ui.HistoryActivity;
import com.phoneprint.app.ui.PreviewActivity;
import com.phoneprint.app.ui.PrinterActivity;
import com.phoneprint.app.ui.SettingsActivity;
import com.phoneprint.app.util.Ui;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_IMAGES = 1002;
    private static final int REQ_MEDIA = 1003;

    private PrinterStore printerStore;
    private TextView printerName;
    private TextView printerSub;
    private View printerDot;
    private LinearLayout recentList;
    private TextView recentEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Ui.lightStatusBar(this);
        printerStore = new PrinterStore(this);

        printerName = findViewById(R.id.printerName);
        printerSub = findViewById(R.id.printerSub);
        printerDot = findViewById(R.id.printerDot);
        recentList = findViewById(R.id.recentList);
        recentEmpty = findViewById(R.id.recentEmpty);

        findViewById(R.id.printerCard).setOnClickListener(v ->
                startActivity(new Intent(this, PrinterActivity.class)));

        findViewById(R.id.pickFile).setOnClickListener(v -> pickDocument());
        findViewById(R.id.quickImage).setOnClickListener(v -> pickImages());
        findViewById(R.id.quickWeb).setOnClickListener(v -> askUrl());
        findViewById(R.id.quickText).setOnClickListener(v -> askText());
        findViewById(R.id.quickClip).setOnClickListener(v -> pasteClipboard());
        findViewById(R.id.allJobs).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.settingsBtn).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        handleIntent(getIntent());
        requestMediaPermission();
    }

    /**
     * 申请读取图片/文件的权限。
     *
     * <p>Android 13 起 READ_MEDIA_IMAGES 是危险权限，必须运行时申请；不申请的话
     * 从系统文件选择器拿到的 content:// 会在打开时抛
     * "has no access to ... forWrite = false"。Android 12 及以下用 READ_EXTERNAL_STORAGE。
     * 用户拒绝也不阻塞主流程——打印 PDF / 文本 / 网页都不需要这个权限。
     */
    private void requestMediaPermission() {
        String perm;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            perm = android.Manifest.permission.READ_MEDIA_IMAGES;
        } else {
            perm = android.Manifest.permission.READ_EXTERNAL_STORAGE;
        }
        if (checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
        }
        requestPermissions(new String[]{perm}, REQ_MEDIA);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA) {
            // 拒绝就算了：只有「选图片」这条路径依赖它，其余功能照常可用
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPrinter();
        refreshRecent();
    }

    // ---------------- 入口 ----------------

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (action == null) return;

        if (Intent.ACTION_VIEW.equals(action)) {
            Uri data = intent.getData();
            if (data != null) {
                takeReadPermission(data);
                ArrayList<String> list = new ArrayList<>();
                list.add(data.toString());
                PreviewActivity.openUris(this, list);
            }
        } else if (Intent.ACTION_SEND.equals(action)) {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (stream != null) {
                takeReadPermission(stream);
                ArrayList<String> list = new ArrayList<>();
                list.add(stream.toString());
                PreviewActivity.openUris(this, list);
            } else if (!TextUtils.isEmpty(text)) {
                String title = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                PreviewActivity.openText(this, TextUtils.isEmpty(title) ? "分享的文本" : title, text);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (uris != null && !uris.isEmpty()) {
                ArrayList<String> list = new ArrayList<>();
                for (Uri u : uris) {
                    takeReadPermission(u);
                    list.add(u.toString());
                }
                PreviewActivity.openUris(this, list);
            }
        }
        // 防止旋转后重复处理
        setIntent(new Intent(this, MainActivity.class));
    }

    private void pickDocument() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/pdf", "image/*", "text/*",
                "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        });
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_PICK);
    }

    private void pickImages() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQ_IMAGES);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode != REQ_PICK && requestCode != REQ_IMAGES) return;
        ArrayList<String> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) {
                    takeReadPermission(uri);
                    uris.add(uri.toString());
                }
            }
        } else if (data.getData() != null) {
            takeReadPermission(data.getData());
            uris.add(data.getData().toString());
        }
        if (uris.isEmpty()) {
            Ui.toast(this, "没有选中文件");
            return;
        }
        PreviewActivity.openUris(this, uris);
    }

    /**
     * 文件选择器给出的是 content:// URI，读取权限只在本次返回时临时有效。
     * 必须转成持久授权，否则预览/打印时再读就会 SecurityException，
     * 表现为“预览空白、打印出白纸”。
     */
    private void takeReadPermission(Uri uri) {
        if (uri == null || !"content".equalsIgnoreCase(uri.getScheme())) return;
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // 有些 provider 不支持持久授权，临时授权仍可用于本次流程
        }
    }

    private void askText() {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_text);
        TextView title = dialog.findViewById(R.id.title);
        TextView subtitle = dialog.findViewById(R.id.subtitle);
        final EditText input = dialog.findViewById(R.id.input);
        title.setText("输入文本");
        subtitle.setText("内容会按纸张宽度自动排版分页。");
        input.setHint("在这里输入或粘贴要打印的文字…");
        dialog.findViewById(R.id.cancelBtn).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.okBtn).setOnClickListener(v -> {
            String text = input.getText().toString();
            if (TextUtils.isEmpty(text.trim())) {
                Ui.toast(this, "内容为空");
                return;
            }
            dialog.dismiss();
            PreviewActivity.openText(this, "文本 " + text.trim().substring(0, Math.min(12, text.trim().length())), text);
        });
        dialog.show();
    }

    private void askUrl() {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_text);
        TextView title = dialog.findViewById(R.id.title);
        TextView subtitle = dialog.findViewById(R.id.subtitle);
        final EditText input = dialog.findViewById(R.id.input);
        title.setText("打印网页");
        subtitle.setText("输入网址，加载完成后按页面原样排版。");
        input.setHint("https://example.com");
        input.setMinLines(1);
        input.setMaxLines(2);
        input.setHeight(Ui.dp(this, 56));
        input.setSingleLine(true);
        dialog.findViewById(R.id.cancelBtn).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.okBtn).setOnClickListener(v -> {
            String url = input.getText().toString().trim();
            if (TextUtils.isEmpty(url)) {
                Ui.toast(this, "请输入网址");
                return;
            }
            dialog.dismiss();
            PreviewActivity.openUrl(this, url);
        });
        dialog.show();
    }

    private void pasteClipboard() {
        ClipboardManager manager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (manager == null || !manager.hasPrimaryClip() || manager.getPrimaryClip() == null
                || manager.getPrimaryClip().getItemCount() == 0) {
            Ui.toast(this, "剪贴板是空的");
            return;
        }
        CharSequence text = manager.getPrimaryClip().getItemAt(0).coerceToText(this);
        if (TextUtils.isEmpty(text)) {
            Ui.toast(this, "剪贴板里没有文字");
            return;
        }
        PreviewActivity.openText(this, "剪贴板文本", text.toString());
    }

    // ---------------- 状态展示 ----------------

    private void refreshPrinter() {
        Printer printer = printerStore.current();
        if (printer == null) {
            printerName.setText("还没有选择打印机");
            printerSub.setText("点此搜索同一 Wi-Fi 下的打印机");
            Ui.setDot(printerDot, false);
        } else {
            printerName.setText(printer.displayName());
            String state = printer.stateText == null || printer.stateText.isEmpty()
                    ? printer.host : printer.stateText + " · " + printer.host;
            printerSub.setText(state);
            Ui.setDot(printerDot, printer.online);
        }
    }

    private void refreshRecent() {
        List<PrintJobRecord> jobs = new PrintJobRecord.Store(this).all();
        recentList.removeAllViews();
        if (jobs.isEmpty()) {
            recentEmpty.setVisibility(View.VISIBLE);
            return;
        }
        recentEmpty.setVisibility(View.GONE);
        LayoutInflater inflater = LayoutInflater.from(this);
        int count = Math.min(3, jobs.size());
        for (int i = 0; i < count; i++) {
            PrintJobRecord job = jobs.get(i);
            View row = inflater.inflate(R.layout.item_job, recentList, false);
            TextView name = row.findViewById(R.id.name);
            TextView meta = row.findViewById(R.id.meta);
            TextView status = row.findViewById(R.id.status);
            View dot = row.findViewById(R.id.dot);
            name.setText(job.name);
            meta.setText(job.printerName + " · " + job.pages + " 页 · " + job.timeText());
            status.setText(job.ok ? "成功" : "失败");
            status.setTextColor(getResources().getColor(job.ok ? R.color.ok : R.color.warn));
            Ui.setDot(dot, job.ok);
            row.setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
            recentList.addView(row);
        }
    }
}
