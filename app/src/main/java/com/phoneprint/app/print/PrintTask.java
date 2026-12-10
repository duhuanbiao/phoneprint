package com.phoneprint.app.print;

import android.content.Context;

import com.phoneprint.app.core.PdfComposer;
import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.PrintSettings;
import com.phoneprint.app.util.Bg;

import java.io.File;
import java.util.List;

/** 一条完整的打印流水线：排版 PDF → IPP 发送 → 记录结果。 */
public final class PrintTask {

    public interface Callback {
        void onStage(String message, float fraction);

        void onDone(boolean ok, String message, PrintJobRecord record);
    }

    private PrintTask() {
    }

    public static void print(final Context context, final Printer printer, final PrintDoc doc,
                             final PrintSettings settings, final String jobName, final Callback callback) {
        final Context app = context.getApplicationContext();
        PrintKeepAliveService.start(app, "正在打印 · " + jobName);
        // 所有回调统一切回主线程
        final Callback cb = new Callback() {
            @Override
            public void onStage(final String message, final float fraction) {
                PrintKeepAliveService.update(app, message, (int) (Math.max(0f, Math.min(1f, fraction)) * 100));
                Bg.post(() -> callback.onStage(message, fraction));
            }

            @Override
            public void onDone(final boolean ok, final String message, final PrintJobRecord record) {
                PrintKeepAliveService.stop(app);
                Bg.post(() -> callback.onDone(ok, message, record));
            }
        };

        final PrintJobRecord[] holder = new PrintJobRecord[1];

        Bg.run(() -> {
            cb.onStage("正在排版文档…", 0.02f);

            if (printer.isRawXqx()) {
                int pages = XqxPrintJob.print(app, printer, doc, settings, jobName,
                        (message, fraction) -> cb.onStage(message, 0.02f + fraction * 0.92f));
                PrintJobRecord record = new PrintJobRecord();
                record.id = String.valueOf(System.currentTimeMillis());
                record.name = jobName;
                record.printerName = printer.displayName();
                record.printerHost = printer.host;
                record.pages = pages;
                record.copies = settings.copies;
                record.paper = settings.paper().label;
                record.time = System.currentTimeMillis();
                record.ok = true;
                record.message = "已发送到打印机（RAW 9100 / XQX）";
                holder[0] = record;
                new PrintJobRecord.Store(app).add(record);
                return record;
            }

            final File temp = new File(app.getCacheDir(), "job_" + System.currentTimeMillis() + ".pdf");
            int written;
            try {
                written = PdfComposer.build(doc, settings, temp, (fraction, message) ->
                        cb.onStage(message, 0.02f + fraction * 0.58f));
            } catch (Exception e) {
                throw new Exception("生成 PDF 失败：" + e.getMessage(), e);
            }

            PrintJobRecord record = new PrintJobRecord();
            record.id = String.valueOf(System.currentTimeMillis());
            record.name = jobName;
            record.printerName = printer.displayName();
            record.printerHost = printer.host;
            record.pages = written;
            record.copies = settings.copies;
            record.paper = settings.paper().label;
            record.time = System.currentTimeMillis();
            record.ok = false;
            holder[0] = record;

            List<String> formats = printer.safeFormats();
            boolean supportsPdf = formats.isEmpty()
                    || containsFormat(formats, "application/pdf")
                    || containsFormat(formats, "application/octet-stream");
            if (printer.capsLoaded && !supportsPdf) {
                temp.delete();
                record.message = "这台打印机不接受 PDF 直传（支持格式：" + join(formats)
                        + "）。可以改用系统打印服务。";
                new PrintJobRecord.Store(app).add(record);
                throw new Exception(record.message);
            }

            cb.onStage("正在连接打印机 " + printer.host + "…", 0.66f);
            IppClient client = new IppClient(printer);
            IppClient.Result result = client.printPdf(temp, settings, jobName, () ->
                    cb.onStage("正在发送打印数据…", 0.78f));
            temp.delete();

            record.ok = result.ok;
            record.message = result.ok ? "已发送到打印机" : result.friendlyError();
            record.remoteJobId = result.jobId;
            new PrintJobRecord.Store(app).add(record);

            if (!result.ok) throw new Exception(result.friendlyError());
            return record;
        }, new Bg.Done<PrintJobRecord>() {
            @Override
            public void onDone(PrintJobRecord value, Exception error) {
                if (error != null) {
                    PrintJobRecord record = holder[0];
                    if (record == null) {
                        record = new PrintJobRecord();
                        record.id = String.valueOf(System.currentTimeMillis());
                        record.name = jobName;
                        record.printerName = printer.displayName();
                        record.printerHost = printer.host;
                        record.ok = false;
                        record.time = System.currentTimeMillis();
                        record.paper = settings.paper().label;
                        record.message = error.getMessage();
                        new PrintJobRecord.Store(app).add(record);
                    }
                    cb.onDone(false, error.getMessage(), record);
                } else {
                    cb.onDone(true, "已发送到「" + printer.displayName() + "」", value);
                }
            }
        });
    }

    private static boolean containsFormat(List<String> formats, String value) {
        for (String f : formats) {
            if (f != null && f.equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    private static String join(List<String> formats) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < formats.size() && i < 5; i++) {
            if (i > 0) sb.append("、");
            sb.append(formats.get(i));
        }
        return sb.toString();
    }
}
