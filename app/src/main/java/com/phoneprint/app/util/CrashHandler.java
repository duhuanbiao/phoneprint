package com.phoneprint.app.util;

import android.content.Context;
import android.os.Build;

import com.phoneprint.app.BuildConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

/** 捕获未处理异常并落盘，用户可在设置里导出诊断日志。 */
public final class CrashHandler implements Thread.UncaughtExceptionHandler {

    private static final String DIR = "crash";

    private final Context app;
    private final Thread.UncaughtExceptionHandler delegate;

    private CrashHandler(Context app, Thread.UncaughtExceptionHandler delegate) {
        this.app = app;
        this.delegate = delegate;
    }

    public static void install(Context context) {
        Thread.UncaughtExceptionHandler current = Thread.getDefaultUncaughtExceptionHandler();
        if (current instanceof CrashHandler) return;
        Thread.setDefaultUncaughtExceptionHandler(
                new CrashHandler(context.getApplicationContext(), current));
    }

    @Override
    public void uncaughtException(Thread thread, Throwable error) {
        try {
            save(app, thread, error);
        } catch (Throwable ignored) {
        }
        if (delegate != null) {
            delegate.uncaughtException(thread, error);
        } else {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(10);
        }
    }

    private static void save(Context app, Thread thread, Throwable error) throws Exception {
        File dir = new File(app.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) return;
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File file = new File(dir, "crash-" + stamp + ".txt");

        StringWriter writer = new StringWriter();
        PrintWriter print = new PrintWriter(writer);
        print.println("time: " + new Date());
        print.println("thread: " + (thread == null ? "?" : thread.getName()));
        print.println("device: " + Build.MANUFACTURER + " " + Build.MODEL
                + " / Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        print.println("abis: " + Arrays.toString(Build.SUPPORTED_ABIS));
        print.println("version: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        print.println();
        error.printStackTrace(print);
        print.flush();

        FileOutputStream out = new FileOutputStream(file);
        try {
            out.write(writer.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    /** 最近的崩溃文件，按时间倒序。 */
    public static File[] recent(Context app, int limit) {
        File dir = new File(app.getFilesDir(), DIR);
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return new File[0];
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        if (files.length <= limit) return files;
        return Arrays.copyOf(files, limit);
    }
}
