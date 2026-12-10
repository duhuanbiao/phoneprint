package com.phoneprint.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import com.phoneprint.app.R;
import com.phoneprint.app.core.PrintSettings;
import com.phoneprint.app.core.source.TextSource;
import com.phoneprint.app.print.Discovery;
import com.phoneprint.app.print.IppClient;
import com.phoneprint.app.print.PrintJobRecord;
import com.phoneprint.app.print.PrintTask;
import com.phoneprint.app.print.Printer;
import com.phoneprint.app.print.PrinterStore;
import com.phoneprint.app.util.Bg;
import com.phoneprint.app.util.Prefs;
import com.phoneprint.app.util.Ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 打印机发现、选择与手动添加。 */
public class PrinterActivity extends Activity implements Discovery.Listener {

    private PrinterStore store;
    private Discovery discovery;
    private final Map<String, Printer> found = new LinkedHashMap<>();
    private LinearLayout savedList;
    private LinearLayout foundList;
    private TextView foundEmpty;
    private TextView savedTitle;
    private TextView scanStatus;
    private ProgressBar scanBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_printer);
        Ui.lightStatusBar(this);
        store = new PrinterStore(this);

        savedList = findViewById(R.id.savedList);
        foundList = findViewById(R.id.foundList);
        foundEmpty = findViewById(R.id.foundEmpty);
        savedTitle = findViewById(R.id.savedTitle);
        scanStatus = findViewById(R.id.scanStatus);
        scanBar = findViewById(R.id.scanBar);

        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.refreshBtn).setOnClickListener(v -> restartScan());
        findViewById(R.id.addBtn).setOnClickListener(v -> showAddDialog());
        findViewById(R.id.systemPrintRow).setOnClickListener(v -> showSystemPrintHelp());

        renderSaved();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderSaved();
        if (Prefs.autoScan(this)) {
            restartScan();
        } else {
            scanStatus.setText("自动搜索已关闭，可点右上角刷新");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopScan();
    }

    private void restartScan() {
        stopScan();
        found.clear();
        renderFound();
        scanBar.setVisibility(View.VISIBLE);
        scanBar.setProgress(5);
        scanStatus.setText("正在搜索附近的打印机…");
        discovery = new Discovery(this);
        discovery.start(this);
    }

    private void stopScan() {
        if (discovery != null) {
            discovery.stop();
            discovery = null;
        }
    }

    // ---------------- Discovery 回调 ----------------

    @Override
    public void onPrinter(final Printer printer, final boolean resolved) {
        runOnUiThread(() -> {
            String key = printer.host + ":" + printer.port;
            for (Printer saved : store.all()) {
                if (saved.host.equals(printer.host) && saved.port == printer.port) {
                    saved.copyRuntimeFrom(printer);
                    store.updateRuntime(saved);
                    renderSaved();
                    return;
                }
            }
            found.put(key, printer);
            renderFound();
        });
    }

    @Override
    public void onStatus(final String message, final int percent) {
        runOnUiThread(() -> {
            scanStatus.setText(message);
            scanBar.setProgress(Math.max(3, percent));
        });
    }

    @Override
    public void onFinished() {
        runOnUiThread(() -> {
            scanBar.setVisibility(View.GONE);
            if (found.isEmpty()) {
                scanStatus.setText("没有发现支持 IPP 的打印机");
                foundEmpty.setText("同一个 Wi-Fi 下没有找到 IPP / AirPrint 设备。可以手动输入打印机 IP 地址。");
                foundEmpty.setVisibility(View.VISIBLE);
            } else {
                scanStatus.setText("发现 " + found.size() + " 台打印机");
                foundEmpty.setVisibility(View.GONE);
            }
        });
    }

    // ---------------- 渲染 ----------------

    private void renderSaved() {
        List<Printer> printers = store.all();
        savedList.removeAllViews();
        savedTitle.setVisibility(printers.isEmpty() ? View.GONE : View.VISIBLE);
        String currentId = store.currentId();
        for (final Printer printer : printers) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_printer, savedList, false);
            bindRow(row, printer, currentId);
            row.setOnClickListener(v -> select(printer));
            row.setOnLongClickListener(v -> {
                showPrinterMenu(printer);
                return true;
            });
            savedList.addView(row);
        }
    }

    private void renderFound() {
        foundList.removeAllViews();
        String currentId = store.currentId();
        for (Printer printer : found.values()) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_printer, foundList, false);
            bindRow(row, printer, currentId);
            row.setOnClickListener(v -> select(printer));
            foundList.addView(row);
        }
        if (found.isEmpty()) {
            foundEmpty.setVisibility(View.VISIBLE);
            if (scanStatus.getText().toString().contains("没有发现")) {
                foundEmpty.setText("同一个 Wi-Fi 下没有找到 IPP / AirPrint 设备。可以手动输入打印机 IP 地址。");
            } else {
                foundEmpty.setText("正在通过 mDNS 和网段扫描查找设备…");
            }
        } else {
            foundEmpty.setVisibility(View.GONE);
        }
    }

    private void bindRow(View row, Printer printer, String currentId) {
        TextView name = row.findViewById(R.id.name);
        TextView sub = row.findViewById(R.id.sub);
        TextView status = row.findViewById(R.id.status);
        ImageView check = row.findViewById(R.id.check);
        View dot = row.findViewById(R.id.dot);

        name.setText(printer.displayName());
        sub.setText(printer.subtitle());
        if (printer.stateText != null && !printer.stateText.isEmpty()) {
            status.setText(printer.stateText);
        } else {
            status.setText(printer.online ? "在线" : "已保存");
        }
        Ui.setDot(dot, printer.online);
        boolean current = printer.id != null && printer.id.equals(currentId);
        check.setVisibility(current ? View.VISIBLE : View.GONE);
    }

    private void select(Printer printer) {
        if (printer.id == null || printer.id.isEmpty()) {
            printer.id = printer.host + ":" + printer.port;
        }
        store.add(printer);
        store.setCurrent(printer.id);
        Ui.toast(this, "已选择「" + printer.displayName() + "」");
        setResult(RESULT_OK);
        finish();
    }

    private void showPrinterMenu(final Printer printer) {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_actions);
        ((TextView) dialog.findViewById(R.id.action1Title)).setText("设为默认");
        ((TextView) dialog.findViewById(R.id.action1Sub)).setText("以后打印优先使用这台");
        ((TextView) dialog.findViewById(R.id.action2Title)).setText("打印测试页");
        ((TextView) dialog.findViewById(R.id.action2Sub)).setText("发送一页测试内容检查连通性");
        dialog.findViewById(R.id.actionDelete).setVisibility(View.VISIBLE);
        ((TextView) dialog.findViewById(R.id.action3Title)).setText("删除打印机");
        ((TextView) dialog.findViewById(R.id.action3Sub)).setText("从常用列表中移除");

        dialog.findViewById(R.id.actionExport).setOnClickListener(v -> {
            dialog.dismiss();
            store.setCurrent(printer.id);
            Ui.toast(this, "已设为默认");
            renderSaved();
        });
        dialog.findViewById(R.id.actionSystem).setOnClickListener(v -> {
            dialog.dismiss();
            printTestPage(printer);
        });
        dialog.findViewById(R.id.actionDelete).setOnClickListener(v -> {
            dialog.dismiss();
            store.remove(printer.id);
            renderSaved();
            Ui.toast(this, "已删除");
        });
        dialog.findViewById(R.id.cancelAction).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void printTestPage(final Printer printer) {
        TextSource doc = new TextSource("打印机测试页", buildTestContent(printer));
        final Dialog progress = Ui.dialog(this, R.layout.dialog_progress);
        progress.setCancelable(false);
        ((TextView) progress.findViewById(R.id.progressTitle)).setText("正在发送测试页");
        ((ProgressBar) progress.findViewById(R.id.progressBar)).setIndeterminate(true);
        progress.findViewById(R.id.progressPercent).setVisibility(View.GONE);
        progress.show();

        PrintTask.print(this, printer, doc, Prefs.defaults(this), "测试页", new PrintTask.Callback() {
            @Override
            public void onStage(String message, float fraction) {
                ((TextView) progress.findViewById(R.id.progressMessage)).setText(message);
            }

            @Override
            public void onDone(boolean ok, String message, PrintJobRecord record) {
                if (progress.isShowing()) progress.dismiss();
                showResult(ok, ok ? "测试页已发送" : "测试失败",
                        ok ? "如果打印机正常出纸，说明连接没问题。" : message);
            }
        });
    }

    private String buildTestContent(Printer printer) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.app_name)).append(" · 连通性测试\n\n");
        sb.append("打印机：").append(printer.displayName()).append("\n");
        if (printer.model != null && !printer.model.isEmpty()) {
            sb.append("型号：").append(printer.model).append("\n");
        }
        sb.append("地址：").append(printer.host).append(":").append(printer.port)
                .append(printer.path).append("\n");
        sb.append("协议：").append(printer.tls ? "IPPS" : "IPP").append("\n");
        sb.append("时间：").append(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", System.currentTimeMillis())).append("\n\n");
        sb.append("如果你能看到这一页，说明手机与打印机之间的 IPP 通道是通的。\n\n");
        String formats = printer.formats == null ? "" : TextUtils.join("、", printer.formats);
        if (!formats.isEmpty()) {
            sb.append("支持格式：").append(formats).append("\n");
        }
        sb.append("\n—— 由 PhonePrint 生成");
        return sb.toString();
    }

    private void showResult(boolean ok, String title, String message) {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_result);
        ImageView icon = dialog.findViewById(R.id.resultIcon);
        icon.setImageResource(ok ? R.drawable.ic_check : R.drawable.ic_warning);
        icon.setColorFilter(getResources().getColor(ok ? R.color.accent : R.color.warn));
        ((TextView) dialog.findViewById(R.id.resultTitle)).setText(title);
        ((TextView) dialog.findViewById(R.id.resultMessage)).setText(message);
        TextView primary = dialog.findViewById(R.id.primaryBtn);
        primary.setText("知道了");
        primary.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    // ---------------- 手动添加 ----------------

    private void showAddDialog() {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_add_printer);
        final EditText nameInput = dialog.findViewById(R.id.nameInput);
        final EditText ip = dialog.findViewById(R.id.ipInput);
        final EditText port = dialog.findViewById(R.id.portInput);
        final EditText path = dialog.findViewById(R.id.pathInput);
        final Switch tls = dialog.findViewById(R.id.tlsSwitch);
        final Switch raw = dialog.findViewById(R.id.rawSwitch);
        final Spinner driver = dialog.findViewById(R.id.driverSpinner);
        ArrayAdapter<String> driverAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"HP M1132 / M1136（XQX）", "HP 1018 / 1020 / 1022（ZJS）"});
        driverAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        driver.setAdapter(driverAdapter);
        final TextView hint = dialog.findViewById(R.id.addHint);
        final TextView connect = dialog.findViewById(R.id.connectBtn);

        raw.setOnCheckedChangeListener((buttonView, checked) -> {
            if (checked) {
                port.setText("9100");
                path.setText("");
                path.setEnabled(false);
                tls.setChecked(false);
                tls.setEnabled(false);
                driver.setVisibility(android.view.View.VISIBLE);
                hint.setText("RAW 9100：手机端直接生成打印机位流（XQX / ZJS），"
                        + "适用于 HP 这类基于主机的机型。");
            } else {
                port.setText("631");
                path.setText("/ipp/print");
                path.setEnabled(true);
                tls.setEnabled(true);
                driver.setVisibility(android.view.View.GONE);
                hint.setText("留空会先试 /ipp/print 等常见地址；连上 CUPS 服务器时会自动列出打印队列。");
            }
        });

        dialog.findViewById(R.id.cancelBtn).setOnClickListener(v -> dialog.dismiss());
        dialog.findViewById(R.id.connectBtn).setOnClickListener(v -> {
            final String host = ip.getText().toString().trim();
            if (TextUtils.isEmpty(host)) {
                hint.setText("请先填写打印机 IP 地址");
                return;
            }
            int portValue;
            try {
                portValue = Integer.parseInt(port.getText().toString().trim());
            } catch (Exception e) {
                portValue = raw.isChecked() ? 9100 : 631;
            }
            final int finalPort = portValue <= 0 ? (raw.isChecked() ? 9100 : 631) : portValue;
            final String finalPath = path.getText().toString().trim();
            final boolean useTls = tls.isChecked();
            final String customName = nameInput.getText().toString().trim();
            connect.setEnabled(false);
            connect.setText("连接中…");
            hint.setText("正在尝试连接 " + host + ":" + finalPort + " …");

            if (raw.isChecked()) {
                Bg.run(() -> {
                    Printer p = new Printer();
                    p.host = host;
                    p.port = finalPort;
                    p.protocol = Printer.PROTO_RAW_XQX;
                    p.rawDriver = driver.getSelectedItemPosition() == 1
                            ? Printer.DRIVER_ZJS : Printer.DRIVER_XQX;
                    p.path = "";
                    p.tls = false;
                    java.net.Socket socket = new java.net.Socket();
                    try {
                        socket.connect(new java.net.InetSocketAddress(host, finalPort), 4000);
                    } finally {
                        try {
                            socket.close();
                        } catch (Exception ignored) {
                        }
                    }
                    p.name = customName.isEmpty() ? "RAW 9100 打印机" : customName;
                    p.online = true;
                    p.stateText = "9100 已连通";
                    return p;
                }, (printer, error) -> {
                    connect.setEnabled(true);
                    connect.setText("连接并保存");
                    if (error != null || printer == null) {
                        hint.setText("连接失败：" + (error == null ? "没有响应" : error.getMessage())
                                + "\n确认路由器上的 p910nd 已转发到 USB 打印机。");
                        return;
                    }
                    saveAndFinish(dialog, printer);
                });
                return;
            }

            Bg.run(() -> attemptConnect(host, finalPort, finalPath, useTls), (outcome, error) -> {
                connect.setEnabled(true);
                connect.setText("连接并保存");
                if (error != null) {
                    hint.setText("连接失败：" + error.getMessage()
                            + "\n确认 IP 正确、打印机已开机，并开启了 IPP/AirPrint。");
                    return;
                }
                if (outcome != null && outcome.printer != null) {
                    saveAndFinish(dialog, outcome.printer);
                    return;
                }
                if (outcome != null && outcome.queues != null && !outcome.queues.isEmpty()) {
                    hint.setText("这台 CUPS 服务器上有 " + outcome.queues.size() + " 个打印队列，请选择。");
                    showQueueChooser(dialog, hint, outcome.queues, host, finalPort, useTls);
                    return;
                }
                hint.setText("没有找到可用的打印队列。\n如果这是 CUPS 服务器，请先在路由器上添加好打印机队列。");
            });
        });
        dialog.show();
    }

    private static class Outcome {
        Printer printer;
        List<IppClient.CupsQueue> queues;
    }

    private Outcome attemptConnect(String host, int port, String path, boolean tls) throws Exception {
        Outcome out = new Outcome();
        Printer probe = new Printer();
        probe.host = host;
        probe.port = port;
        probe.tls = tls;
        probe.path = TextUtils.isEmpty(path) ? "/ipp/print" : (path.startsWith("/") ? path : "/" + path);

        IppClient client = new IppClient(probe, 4000, 8000);
        IppClient.Result result = client.getPrinterAttributes();
        if (result.ok) {
            IppClient.enrich(probe, result);
            probe.online = true;
            out.printer = probe;
            return out;
        }
        // 完全连不上就不用再试其它路径，避免长时间等待
        if (result.status == -1) throw new Exception(result.friendlyError());

        // 有 IPP 响应但路径不是打印机：先问 CUPS 服务器上有哪些队列
        List<IppClient.CupsQueue> queues = client.cupsGetPrinters();
        if (!queues.isEmpty()) {
            out.queues = queues;
            return out;
        }

        Printer discovered = IppClient.probe(host, port, tls);
        if (discovered != null) {
            out.printer = discovered;
            return out;
        }
        throw new Exception(result.friendlyError());
    }

    private void saveAndFinish(Dialog dialog, Printer printer) {
        printer.id = printer.host + ":" + printer.port;
        store.add(printer);
        store.setCurrent(printer.id);
        dialog.dismiss();
        Ui.toast(PrinterActivity.this, "已添加「" + printer.displayName() + "」");
        renderSaved();
        setResult(RESULT_OK);
        finish();
    }

    private void showQueueChooser(final Dialog addDialog, final TextView hint,
                                  final List<IppClient.CupsQueue> queues, final String host,
                                  final int port, final boolean tls) {
        String[] items = new String[queues.size()];
        for (int i = 0; i < queues.size(); i++) {
            IppClient.CupsQueue q = queues.get(i);
            items[i] = q.model == null || q.model.isEmpty() ? q.name : q.name + "  ·  " + q.model;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("选择打印队列")
                .setItems(items, (d, which) -> {
                    final IppClient.CupsQueue q = queues.get(which);
                    hint.setText("正在连接队列 " + q.name + " …");
                    Bg.run(() -> {
                        Printer p = new Printer();
                        p.host = host;
                        p.port = port;
                        p.tls = tls;
                        p.path = q.path();
                        IppClient.Result r = new IppClient(p, 4000, 8000).getPrinterAttributes();
                        if (!r.ok) throw new Exception(r.friendlyError());
                        IppClient.enrich(p, r);
                        // 队列名往往是 HP_LaserJet_... 这种机器名，用型号做显示名更好读
                        if (q.model != null && !q.model.trim().isEmpty()) p.name = q.model.trim();
                        if (p.name == null || p.name.trim().isEmpty()) p.name = q.name;
                        p.online = true;
                        return p;
                    }, (printer, error) -> {
                        if (error != null) {
                            hint.setText("队列连接失败：" + error.getMessage());
                            return;
                        }
                        saveAndFinish(addDialog, printer);
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showSystemPrintHelp() {
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_result);
        ((ImageView) dialog.findViewById(R.id.resultIcon)).setImageResource(R.drawable.ic_warning);
        ((TextView) dialog.findViewById(R.id.resultTitle)).setText("需要厂商驱动的打印机");
        ((TextView) dialog.findViewById(R.id.resultMessage)).setText(
                "蓝牙、USB 以及部分老式打印机不支持 IPP 直传。\n\n在预览页右上角选择「用系统打印服务」，"
                        + "Android 会调用已安装的打印插件（如 Mopria、HP、Canon）完成输出。");
        TextView primary = dialog.findViewById(R.id.primaryBtn);
        primary.setText("知道了");
        primary.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }
}
