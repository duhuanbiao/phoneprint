package com.phoneprint.app.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.phoneprint.app.BuildConfig;
import com.phoneprint.app.print.PrintJobRecord;
import com.phoneprint.app.print.Printer;
import com.phoneprint.app.print.PrinterStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 收集设备/打印机/任务/崩溃信息，供用户一键导出反馈。 */
public final class Diagnostics {

    private Diagnostics() {
    }

    /** 导出诊断报告，返回给用户看的位置描述。 */
    public static String export(Context context) throws Exception {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String name = "phoneprint-" + stamp + ".txt";
        byte[] data = build(context).getBytes("UTF-8");

        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/PhonePrint");
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                OutputStream out = resolver.openOutputStream(uri);
                if (out != null) {
                    try {
                        out.write(data);
                    } finally {
                        out.close();
                    }
                }
                return "下载/PhonePrint/" + name;
            }
        }

        File dir = context.getExternalFilesDir(null);
        if (dir == null) dir = context.getFilesDir();
        File file = new File(dir, name);
        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(data);
        } finally {
            out.close();
        }
        return file.getAbsolutePath();
    }

    private static String build(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("PhonePrint 诊断报告\n");
        sb.append("时间: ").append(new Date()).append('\n');
        sb.append("版本: ").append(BuildConfig.VERSION_NAME)
                .append(" (").append(BuildConfig.VERSION_CODE).append(")\n");
        sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("系统: Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("ABI: ").append(String.join(",", Build.SUPPORTED_ABIS)).append('\n');
        sb.append("品牌/ROM: ").append(Build.BRAND).append(" / ").append(Build.DISPLAY).append('\n');
        sb.append('\n');

        sb.append("== 打印机 ==\n");
        List<Printer> printers = new PrinterStore(context).all();
        if (printers.isEmpty()) {
            sb.append("(无)\n");
        } else {
            for (Printer p : printers) {
                sb.append("- ").append(p.displayName())
                        .append(" | ").append(p.host).append(':').append(p.port)
                        .append(" | ").append(p.protocolLabel())
                        .append(" | state=").append(p.stateText)
                        .append('\n');
            }
        }
        sb.append('\n');

        sb.append("== 最近任务 ==\n");
        List<PrintJobRecord> jobs = new PrintJobRecord.Store(context).all();
        if (jobs.isEmpty()) {
            sb.append("(无)\n");
        } else {
            int limit = Math.min(jobs.size(), 15);
            for (int i = 0; i < limit; i++) {
                PrintJobRecord r = jobs.get(i);
                sb.append("- ").append(r.timeText())
                        .append(" | ").append(r.ok ? "成功" : "失败")
                        .append(" | ").append(r.name)
                        .append(" | ").append(r.printerName)
                        .append(" | ").append(r.pages).append(" 页")
                        .append(" | ").append(r.message)
                        .append('\n');
            }
        }
        sb.append('\n');

        sb.append("== 崩溃记录 ==\n");
        File[] crashes = CrashHandler.recent(context, 5);
        if (crashes.length == 0) {
            sb.append("(无)\n");
        } else {
            for (File f : crashes) {
                sb.append("--- ").append(f.getName()).append(" ---\n");
                try {
                    byte[] bytes = new byte[(int) Math.min(64 * 1024, f.length())];
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    try {
                        int read = in.read(bytes);
                        if (read > 0) sb.append(new String(bytes, 0, read, "UTF-8"));
                    } finally {
                        in.close();
                    }
                } catch (Exception e) {
                    sb.append("(读取失败: ").append(e.getMessage()).append(")\n");
                }
                sb.append('\n');
            }
        }
        return sb.toString();
    }
}
