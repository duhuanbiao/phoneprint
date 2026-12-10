package com.phoneprint.app.core.source;

import com.phoneprint.app.core.docx.DocxDoc;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import com.phoneprint.app.core.PrintDoc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 根据 URI 判断内容类型并生成对应的 PrintDoc。 */
public final class SourceLoader {

    private SourceLoader() {
    }

    public static String displayName(Context context, Uri uri) {
        String name = null;
        try (Cursor c = context.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        if (name == null) name = uri.getLastPathSegment();
        if (name == null) name = "未命名文档";
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        return name;
    }

    public static String mimeOf(Context context, Uri uri) {
        String mime = null;
        try {
            mime = context.getContentResolver().getType(uri);
        } catch (Exception ignored) {
        }
        if (mime == null || "application/octet-stream".equals(mime)) {
            String name = displayName(context, uri);
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                String ext = name.substring(dot + 1).toLowerCase();
                String guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (guessed != null) mime = guessed;
            }
        }
        return mime == null ? "application/octet-stream" : mime;
    }

    public static boolean isHtml(Context context, Uri uri) {
        String mime = mimeOf(context, uri);
        if ("text/html".equals(mime) || "application/xhtml+xml".equals(mime)) return true;
        String name = displayName(context, uri).toLowerCase();
        return name.endsWith(".html") || name.endsWith(".htm") || name.endsWith(".mht");
    }

    public static boolean isImage(Context context, Uri uri) {
        String mime = mimeOf(context, uri);
        if (mime.startsWith("image/")) return true;
        String name = displayName(context, uri).toLowerCase();
        return name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                || name.endsWith(".webp") || name.endsWith(".bmp") || name.endsWith(".gif")
                || name.endsWith(".heic");
    }

    public static PrintDoc load(Context context, Uri uri, String name, String mime) throws Exception {
        String lower = name == null ? "" : name.toLowerCase();
        if (mime == null) mime = mimeOf(context, uri);

        if (mime.contains("pdf") || lower.endsWith(".pdf")) {
            return new PdfSource(context, uri, name);
        }
        if (mime.startsWith("image/") || isImage(context, uri)) {
            List<Uri> list = new ArrayList<>();
            list.add(uri);
            return new ImageSource(context, list, name);
        }
        if (lower.endsWith(".doc")) {
            try {
                return new com.phoneprint.app.core.doc.DocSource(name, readBytes(context, uri));
            } catch (Exception e) {
                throw new IOException("这个 .doc 解析失败，请另存为 .docx 或 PDF 后再打印");
            }
        }
        if (lower.endsWith(".xls") || lower.endsWith(".ppt")) {
            throw new IOException("旧版 .xls/.ppt 暂不支持，请另存为 .xlsx/.pptx，或使用系统打印服务。");
        }
        if (lower.endsWith(".docx") || lower.endsWith(".docm")) {
            try {
                return DocxDoc.parse(context, uri, name);
            } catch (Exception e) {
                // 解析失败时退回纯文字提取，至少保证能打出来
                return OfficeParser.parse(context, uri, name);
            }
        }
        if (lower.endsWith(".pptx") || lower.endsWith(".pptm")) {
            try {
                return com.phoneprint.app.core.pptx.PptxDoc.parse(context, uri, name);
            } catch (Exception e) {
                // 版式渲染失败时退回大纲文本：至少还能看内容
                return OfficeParser.parse(context, uri, name);
            }
        }
        if (lower.endsWith(".xlsx") || lower.endsWith(".xlsm")) {
            return OfficeParser.parse(context, uri, name);
        }
        if (lower.endsWith(".csv")) {
            return new GridSource(name, parseCsv(readText(context, uri)));
        }
        if (mime.startsWith("text/") || lower.endsWith(".txt") || lower.endsWith(".md")
                || lower.endsWith(".log") || lower.endsWith(".json") || lower.endsWith(".xml")) {
            return new TextSource(name, readText(context, uri));
        }

        byte[] head = readHead(context, uri, 8);
        if (head.length >= 4 && head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F') {
            return new PdfSource(context, uri, name);
        }
        if (head.length >= 8 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF
                && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) {
            try {
                return new com.phoneprint.app.core.doc.DocSource(name, readBytes(context, uri));
            } catch (Exception ignored) {
            }
        }
        if (head.length >= 4 && head[0] == 'P' && head[1] == 'K') {
            try {
                return DocxDoc.parse(context, uri, name);
            } catch (Exception ignored) {
            }
            return OfficeParser.parse(context, uri, name);
        }
        String text = readText(context, uri);
        if (!text.isEmpty()) return new TextSource(name, text);
        throw new IOException("不支持的文件类型：" + mime);
    }

    private static byte[] readBytes(Context context, Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("无法打开文件");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static byte[] readHead(Context context, Uri uri, int n) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return new byte[0];
            byte[] buf = new byte[n];
            int read = in.read(buf);
            if (read <= 0) return new byte[0];
            if (read == n) return buf;
            byte[] out = new byte[read];
            System.arraycopy(buf, 0, out, 0, read);
            return out;
        } catch (Exception e) {
            return new byte[0];
        }
    }

    public static String readText(Context context, Uri uri) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("无法读取文件");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 8 * 1024 * 1024) break;
                out.write(buf, 0, n);
            }
            byte[] data = out.toByteArray();
            if (data.length == 0) return "";
            if (data.length > 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
                return new String(data, 3, data.length - 3, StandardCharsets.UTF_8);
            }
            String utf8 = decodeStrict(data, StandardCharsets.UTF_8);
            if (utf8 != null) return utf8;
            String gbk = decodeStrict(data, Charset.forName("GBK"));
            if (gbk != null) return gbk;
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    private static String decodeStrict(byte[] data, Charset charset) {
        try {
            return charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data))
                    .toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    public static List<String[]> parseCsv(String text) {
        List<String[]> rows = new ArrayList<>();
        if (text == null) return rows;
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n') {
                cells.add(cell.toString());
                cell.setLength(0);
                rows.add(cells.toArray(new String[0]));
                cells.clear();
                if (rows.size() > 5000) break;
            } else if (c != '\r') {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !cells.isEmpty()) {
            cells.add(cell.toString());
            rows.add(cells.toArray(new String[0]));
        }
        return rows;
    }
}
