package com.phoneprint.app.ui;

import android.app.Dialog;
import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import com.phoneprint.app.R;
import com.phoneprint.app.core.PaperSize;
import com.phoneprint.app.core.PrintSettings;
import com.phoneprint.app.print.Printer;
import com.phoneprint.app.util.Ui;

/** 打印选项弹窗。 */
public class OptionsDialog {

    public interface Callback {
        void onApplied();
    }

    private final android.app.Activity activity;
    private final PrintSettings settings;
    private final int pageCount;
    private final int currentPage;
    private final Callback callback;
    private final boolean showPerSheet;
    private Dialog dialog;

    public OptionsDialog(android.app.Activity activity, PrintSettings settings, int pageCount,
                         int currentPage, Printer printer, Callback callback) {
        this(activity, settings, pageCount, currentPage, printer, callback, false);
    }

    /**
     * @param showPerSheet 是否显示「每页张数」。只有固定版式的来源（PPT / PDF / 图片）
     *                     才有多页合一张的意义；Word/纯文本重排后已经填满纸面。
     */
    public OptionsDialog(android.app.Activity activity, PrintSettings settings, int pageCount,
                         int currentPage, Printer printer, Callback callback,
                         boolean showPerSheet) {
        this.activity = activity;
        this.settings = settings;
        this.pageCount = Math.max(1, pageCount);
        this.currentPage = currentPage;
        this.callback = callback;
        this.showPerSheet = showPerSheet;
    }

    public void show() {
        dialog = Ui.dialog(activity, R.layout.dialog_options);
        com.phoneprint.app.util.MaxHeightScrollView scroll = dialog.findViewById(R.id.optionsScroll);
        int available = Ui.screenHeight(activity) - Ui.dp(activity, 300);
        scroll.setMaxHeight(Math.max(Ui.dp(activity, 320), Math.min(Ui.dp(activity, 620), available)));
        final TextView copiesValue = dialog.findViewById(R.id.copiesValue);
        final EditText rangeInput = dialog.findViewById(R.id.rangeInput);
        final Spinner paperSpinner = dialog.findViewById(R.id.paperSpinner);
        final Spinner scaleSpinner = dialog.findViewById(R.id.scaleSpinner);
        final Spinner duplexSpinner = dialog.findViewById(R.id.duplexSpinner);
        final Spinner qualitySpinner = dialog.findViewById(R.id.qualitySpinner);
        final Switch monoSwitch = dialog.findViewById(R.id.monoSwitch);
        final SeekBar scaleSeek = dialog.findViewById(R.id.scaleSeek);
        final TextView scaleValue = dialog.findViewById(R.id.scaleValue);
        final View scaleBox = dialog.findViewById(R.id.scaleBox);
        final TextView rangeAll = dialog.findViewById(R.id.rangeAll);
        final TextView rangeCurrent = dialog.findViewById(R.id.rangeCurrent);
        final TextView rangeCustom = dialog.findViewById(R.id.rangeCustom);
        final TextView orientAuto = dialog.findViewById(R.id.orientAuto);
        final TextView orientPortrait = dialog.findViewById(R.id.orientPortrait);
        final TextView orientLandscape = dialog.findViewById(R.id.orientLandscape);

        copiesValue.setText(String.valueOf(settings.copies));
        dialog.findViewById(R.id.copiesMinus).setOnClickListener(v -> {
            int value = Math.max(1, parse(copiesValue.getText().toString()) - 1);
            copiesValue.setText(String.valueOf(value));
        });
        dialog.findViewById(R.id.copiesPlus).setOnClickListener(v -> {
            int value = Math.min(99, parse(copiesValue.getText().toString()) + 1);
            copiesValue.setText(String.valueOf(value));
        });

        // 纸张
        ArrayAdapter<String> paperAdapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, PaperSize.labels());
        paperAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        paperSpinner.setAdapter(paperAdapter);
        paperSpinner.setSelection(PaperSize.indexOf(settings.paperId));

        // 缩放
        String[] scales = {"适合纸张大小", "实际大小", "自定义比例"};
        ArrayAdapter<String> scaleAdapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, scales);
        scaleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        scaleSpinner.setAdapter(scaleAdapter);
        scaleSpinner.setSelection(settings.scaleMode);
        scaleSeek.setProgress(Math.max(0, Math.min(190, settings.scalePercent - 10)));
        scaleValue.setText(settings.scalePercent + "%");
        scaleBox.setVisibility(settings.scaleMode == PrintSettings.SCALE_PERCENT ? View.VISIBLE : View.GONE);
        scaleSpinner.setOnItemSelectedListener(new SimpleItemSelected() {
            @Override
            public void onSelected(int position) {
                scaleBox.setVisibility(position == PrintSettings.SCALE_PERCENT ? View.VISIBLE : View.GONE);
            }
        });
        scaleSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                scaleValue.setText((progress + 10) + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        // 双面 / 质量
        ArrayAdapter<String> duplexAdapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, new String[]{"单面", "双面（长边翻转）", "双面（短边翻转）"});
        duplexAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        duplexSpinner.setAdapter(duplexAdapter);
        duplexSpinner.setSelection(settings.duplex);

        ArrayAdapter<String> qualityAdapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, new String[]{"草稿（省墨）", "标准", "高质量"});
        qualityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        qualitySpinner.setAdapter(qualityAdapter);
        qualitySpinner.setSelection(settings.quality);

        monoSwitch.setChecked(settings.monochrome);

        // 范围
        final int[] rangeMode = {0};
        if (TextUtils.isEmpty(settings.range)) {
            rangeMode[0] = 0;
        } else if (settings.range.trim().equals(String.valueOf(currentPage + 1))) {
            rangeMode[0] = 1;
        } else {
            rangeMode[0] = 2;
            rangeInput.setText(settings.range);
            rangeInput.setVisibility(View.VISIBLE);
        }
        applyRangeMode(rangeMode[0], rangeAll, rangeCurrent, rangeCustom, rangeInput);
        rangeAll.setOnClickListener(v -> {
            rangeMode[0] = 0;
            applyRangeMode(0, rangeAll, rangeCurrent, rangeCustom, rangeInput);
        });
        rangeCurrent.setOnClickListener(v -> {
            rangeMode[0] = 1;
            applyRangeMode(1, rangeAll, rangeCurrent, rangeCustom, rangeInput);
        });
        rangeCustom.setOnClickListener(v -> {
            rangeMode[0] = 2;
            applyRangeMode(2, rangeAll, rangeCurrent, rangeCustom, rangeInput);
        });

        // 方向
        final int[] orient = {settings.orientation};
        applyOrientation(orient[0], orientAuto, orientPortrait, orientLandscape);
        orientAuto.setOnClickListener(v -> {
            orient[0] = PrintSettings.ORIENT_AUTO;
            applyOrientation(orient[0], orientAuto, orientPortrait, orientLandscape);
        });
        orientPortrait.setOnClickListener(v -> {
            orient[0] = PrintSettings.ORIENT_PORTRAIT;
            applyOrientation(orient[0], orientAuto, orientPortrait, orientLandscape);
        });
        orientLandscape.setOnClickListener(v -> {
            orient[0] = PrintSettings.ORIENT_LANDSCAPE;
            applyOrientation(orient[0], orientAuto, orientPortrait, orientLandscape);
        });

        dialog.findViewById(R.id.closeBtn).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.cancelBtn).setOnClickListener(v -> dialog.dismiss());

        // 每页张数（讲义模式）：只对固定版式来源显示
        final int[] perSheet = {Math.max(1, settings.perSheet)};
        View perSheetBox = dialog.findViewById(R.id.perSheetBox);
        if (showPerSheet) {
            perSheetBox.setVisibility(View.VISIBLE);
            TextView[] chips = {
                    dialog.findViewById(R.id.perSheet1),
                    dialog.findViewById(R.id.perSheet2),
                    dialog.findViewById(R.id.perSheet4),
                    dialog.findViewById(R.id.perSheet6)
            };
            final int[] values = {1, 2, 4, 6};
            Runnable refreshChips = () -> {
                for (int i = 0; i < chips.length; i++) {
                    boolean on = perSheet[0] == values[i];
                    chips[i].setBackgroundResource(on ? R.drawable.bg_segment_on : R.drawable.bg_segment);
                    chips[i].setTextColor(activity.getResources()
                            .getColor(on ? R.color.accent : R.color.ink2));
                }
            };
            for (int i = 0; i < chips.length; i++) {
                final int value = values[i];
                chips[i].setOnClickListener(v -> {
                    perSheet[0] = value;
                    refreshChips.run();
                });
            }
            refreshChips.run();
            TextView hint = dialog.findViewById(R.id.perSheetHint);
            hint.setText(pageCount > 1
                    ? "讲义模式：一张纸上放多页，共 " + pageCount + " 页。"
                    : "讲义模式：一张纸上放多页幻灯片，省纸。");
        } else {
            perSheetBox.setVisibility(View.GONE);
            perSheet[0] = 1;
        }

        dialog.findViewById(R.id.okBtn).setOnClickListener(v -> {
            settings.copies = Math.max(1, parse(copiesValue.getText().toString()));
            settings.perSheet = perSheet[0];
            settings.paperId = PaperSize.ALL[paperSpinner.getSelectedItemPosition()].id;
            settings.orientation = orient[0];
            settings.scaleMode = scaleSpinner.getSelectedItemPosition();
            settings.scalePercent = scaleSeek.getProgress() + 10;
            settings.monochrome = monoSwitch.isChecked();
            settings.duplex = duplexSpinner.getSelectedItemPosition();
            settings.quality = qualitySpinner.getSelectedItemPosition();

            if (rangeMode[0] == 0) {
                settings.range = "";
            } else if (rangeMode[0] == 1) {
                settings.range = String.valueOf(currentPage + 1);
            } else {
                String text = rangeInput.getText().toString().trim();
                if (!PrintSettings.isValidRange(pageCount, text)) {
                    Ui.toast(activity, "页码范围格式不对，示例：1-3,5");
                    return;
                }
                settings.range = text;
            }
            dialog.dismiss();
            if (callback != null) callback.onApplied();
        });
        dialog.show();
    }

    private void applyRangeMode(int mode, TextView all, TextView current, TextView custom, EditText input) {
        Ui.setSelectedSegment(all, mode == 0, activity);
        Ui.setSelectedSegment(current, mode == 1, activity);
        Ui.setSelectedSegment(custom, mode == 2, activity);
        input.setVisibility(mode == 2 ? View.VISIBLE : View.GONE);
    }

    private void applyOrientation(int value, TextView auto, TextView portrait, TextView landscape) {
        Ui.setSelectedSegment(auto, value == PrintSettings.ORIENT_AUTO, activity);
        Ui.setSelectedSegment(portrait, value == PrintSettings.ORIENT_PORTRAIT, activity);
        Ui.setSelectedSegment(landscape, value == PrintSettings.ORIENT_LANDSCAPE, activity);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 1;
        }
    }

    private abstract static class SimpleItemSelected implements android.widget.AdapterView.OnItemSelectedListener {
        @Override
        public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
            onSelected(position);
        }

        @Override
        public void onNothingSelected(android.widget.AdapterView<?> parent) {
        }

        abstract void onSelected(int position);
    }
}
