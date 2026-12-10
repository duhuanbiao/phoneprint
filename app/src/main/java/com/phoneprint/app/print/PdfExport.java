package com.phoneprint.app.print;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import com.phoneprint.app.core.PdfComposer;
import com.phoneprint.app.core.PrintDoc;
import com.phoneprint.app.core.PrintSettings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 把文档导出成 PDF 保存到本地。 */
public final class PdfExport {

    public static class Result {
        public File file;
        public Uri uri;
        public String displayPath;
    }

    private PdfExport() {
    }

    public static Result export(Context context, PrintDoc doc, PrintSettings settings, String name) throws Exception {
        File cache = new File(context.getCacheDir(), "export_" + System.currentTimeMillis() + ".pdf");
        PdfComposer.build(doc, settings, cache, null);

        String safe = sanitize(name);
        if (!safe.toLowerCase().endsWith(".pdf")) safe += ".pdf";

        Result result = new Result();
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, safe);
            values.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PhonePrint");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("无法创建下载文件");
            try (OutputStream out = context.getContentResolver().openOutputStream(uri);
                 InputStream in = new FileInputStream(cache)) {
                if (out == null) throw new Exception("无法写入下载目录");
                copy(in, out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            context.getContentResolver().update(uri, done, null, null);
            result.uri = uri;
            result.displayPath = "下载/PhonePrint/" + safe;
        } else {
            File dir = context.getExternalFilesDir("PhonePrint");
            if (dir == null) dir = new File(context.getFilesDir(), "PhonePrint");
            if (!dir.exists()) dir.mkdirs();
            File target = new File(dir, safe);
            try (InputStream in = new FileInputStream(cache);
                 OutputStream out = new FileOutputStream(target)) {
                copy(in, out);
            }
            result.file = target;
            result.displayPath = target.getAbsolutePath();
        }
        cache.delete();
        return result;
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.flush();
    }

    private static String sanitize(String name) {
        if (name == null || name.trim().isEmpty()) return "PhonePrint";
        String s = name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }
}
