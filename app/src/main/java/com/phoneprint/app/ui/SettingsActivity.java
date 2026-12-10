package com.phoneprint.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.widget.Switch;
import android.widget.TextView;

import com.phoneprint.app.BuildConfig;
import com.phoneprint.app.R;
import com.phoneprint.app.core.PaperSize;
import com.phoneprint.app.core.PrintSettings;
import com.phoneprint.app.util.Bg;
import com.phoneprint.app.util.Diagnostics;
import com.phoneprint.app.util.Prefs;
import com.phoneprint.app.util.Ui;

/** 默认打印参数设置。 */
public class SettingsActivity extends Activity {

    private PrintSettings settings;
    private TextView paperValue;
    private TextView colorValue;
    private TextView duplexValue;
    private TextView qualityValue;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        Ui.lightStatusBar(this);
        settings = Prefs.defaults(this);

        paperValue = findViewById(R.id.paperValue);
        colorValue = findViewById(R.id.colorValue);
        duplexValue = findViewById(R.id.duplexValue);
        qualityValue = findViewById(R.id.qualityValue);

        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.rowPaper).setOnClickListener(v -> choosePaper());
        findViewById(R.id.rowColor).setOnClickListener(v -> chooseColor());
        findViewById(R.id.rowDuplex).setOnClickListener(v -> chooseDuplex());
        findViewById(R.id.rowQuality).setOnClickListener(v -> chooseQuality());
        findViewById(R.id.rowLicense).setOnClickListener(v -> showLicense());
        findViewById(R.id.rowDiagnostics).setOnClickListener(v -> exportDiagnostics());

        ((TextView) findViewById(R.id.aboutVersion)).setText(
                getString(R.string.app_name) + " " + BuildConfig.VERSION_NAME);

        Switch autoScan = findViewById(R.id.autoScanSwitch);
        autoScan.setChecked(Prefs.autoScan(this));
        autoScan.setOnCheckedChangeListener((buttonView, isChecked) -> Prefs.setAutoScan(this, isChecked));

        bind();
    }

    private void bind() {
        paperValue.setText(settings.paper().label.split("  ")[0]);
        colorValue.setText(settings.monochrome ? "黑白" : "彩色");
        duplexValue.setText(settings.duplexLabel());
        qualityValue.setText(settings.quality == PrintSettings.QUALITY_DRAFT ? "草稿"
                : settings.quality == PrintSettings.QUALITY_HIGH ? "高质量" : "标准");
    }

    private void save() {
        Prefs.saveDefaults(this, settings);
        bind();
    }

    private void choosePaper() {
        new AlertDialog.Builder(this)
                .setTitle("默认纸张")
                .setItems(PaperSize.labels().toArray(new String[0]), (dialog, which) -> {
                    settings.paperId = PaperSize.ALL[which].id;
                    save();
                })
                .show();
    }

    private void chooseColor() {
        new AlertDialog.Builder(this)
                .setTitle("默认颜色")
                .setItems(new String[]{"彩色", "黑白（灰度）"}, (dialog, which) -> {
                    settings.monochrome = which == 1;
                    save();
                })
                .show();
    }

    private void chooseDuplex() {
        new AlertDialog.Builder(this)
                .setTitle("默认双面")
                .setItems(new String[]{"单面", "双面（长边翻转）", "双面（短边翻转）"}, (dialog, which) -> {
                    settings.duplex = which;
                    save();
                })
                .show();
    }

    private void chooseQuality() {
        new AlertDialog.Builder(this)
                .setTitle("打印质量")
                .setItems(new String[]{"草稿（省墨）", "标准", "高质量"}, (dialog, which) -> {
                    settings.quality = which;
                    save();
                })
                .show();
    }

    private void showLicense() {
        String text = "本应用以 GPL-3.0 许可开源，源码地址：\n" + BuildConfig.SOURCE_URL
                + "\n\n隐私：不收集、不上传任何数据。打印内容只在本机与局域网打印机之间传输；"
                + "诊断日志仅在你主动导出时生成，保存在本地。\n\n"
                + "使用的开源组件：\n"
                + "· jbigkit（Markus Kuhn）GPL-2.0\n"
                + "· foo2zjs / foo2xqx（Rick Richardson）GPL-2.0\n"
                + "· Apache POI 3.17、Commons Codec、Commons Collections4（Apache-2.0）\n"
                + "· 其余代码为本项目原创";
        new AlertDialog.Builder(this)
                .setTitle("开源许可与隐私")
                .setMessage(text)
                .setPositiveButton("知道了", null)
                .setNeutralButton("复制源码地址", (dialog, which) -> {
                    android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(
                                android.content.ClipData.newPlainText("源码地址", BuildConfig.SOURCE_URL));
                        Ui.toast(this, "已复制源码地址");
                    }
                })
                .show();
    }

    private void exportDiagnostics() {
        final TextView hint = findViewById(R.id.diagnosticsHint);
        hint.setText("正在生成诊断日志…");
        Bg.run(() -> Diagnostics.export(this), (path, error) -> {
            if (error != null) {
                hint.setText("导出失败：" + error.getMessage());
                return;
            }
            hint.setText("已保存：" + path);
            new AlertDialog.Builder(this)
                    .setTitle("诊断日志已导出")
                    .setMessage("位置：" + path + "\n\n把它发给开发者，可以更快定位打印失败的原因。")
                    .setPositiveButton("知道了", null)
                    .show();
        });
    }
}
