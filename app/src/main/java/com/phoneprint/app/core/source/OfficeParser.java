package com.phoneprint.app.core.source;

import android.content.Context;
import android.net.Uri;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import com.phoneprint.app.core.PrintDoc;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 轻量 Office 解析：docx 取正文与标题层级，xlsx 取首张工作表，pptx 取每页文字。
 * 不追求原版式还原，只保证内容可读、可打印。
 */
public final class OfficeParser {

    private OfficeParser() {
    }

    public static PrintDoc parse(Context context, Uri uri, String name) throws IOException {
        String lower = name == null ? "" : name.toLowerCase();
        Map<String, byte[]> entries = readZip(context, uri);
        if (entries.isEmpty()) throw new IOException("文件损坏或不是有效的 Office 文档");

        if (lower.endsWith(".docx") || lower.endsWith(".docm") || entries.containsKey("word/document.xml")) {
            return parseDocx(entries, name);
        }
        if (lower.endsWith(".xlsx") || lower.endsWith(".xlsm") || entries.containsKey("xl/workbook.xml")) {
            return parseXlsx(entries, name);
        }
        if (lower.endsWith(".pptx") || lower.endsWith(".pptm") || containsSlide(entries)) {
            return parsePptx(entries, name);
        }
        throw new IOException("无法识别的 Office 文档");
    }

    private static boolean containsSlide(Map<String, byte[]> entries) {
        for (String key : entries.keySet()) {
            if (key.startsWith("ppt/slides/slide")) return true;
        }
        return false;
    }

    private static Map<String, byte[]> readZip(Context context, Uri uri) throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        try (InputStream raw = context.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("无法打开文件");
            ZipInputStream zip = new ZipInputStream(raw);
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String entryName = entry.getName();
                if (!(entryName.endsWith(".xml") || entryName.endsWith(".rels"))) continue;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buf)) > 0) out.write(buf, 0, n);
                map.put(entryName, out.toByteArray());
            }
        }
        return map;
    }

    private static XmlPullParser parser(byte[] data) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(new java.io.ByteArrayInputStream(data), "UTF-8");
        return p;
    }

    private static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String attrName = p.getAttributeName(i);
            if (attrName != null && (attrName.equals(name) || attrName.endsWith(":" + name))) {
                return p.getAttributeValue(i);
            }
        }
        return null;
    }

    private static String localName(XmlPullParser p) {
        String n = p.getName();
        if (n == null) return "";
        int colon = n.indexOf(':');
        return colon >= 0 ? n.substring(colon + 1) : n;
    }

    // ---------------- docx ----------------

    private static PrintDoc parseDocx(Map<String, byte[]> entries, String name) throws IOException {
        byte[] doc = entries.get("word/document.xml");
        if (doc == null) throw new IOException("文档缺少正文内容");
        List<TextSource.Block> blocks = new ArrayList<>();
        try {
            XmlPullParser p = parser(doc);
            StringBuilder para = new StringBuilder();
            boolean inParagraph = false;
            int headingLevel = 0;
            boolean bullet = false;
            boolean inTable = false;
            StringBuilder tableRow = new StringBuilder();
            final boolean[] firstCell = {true};

            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = localName(p);
                    switch (tag) {
                        case "p":
                            inParagraph = true;
                            para.setLength(0);
                            headingLevel = 0;
                            bullet = false;
                            break;
                        case "pStyle": {
                            String val = attr(p, "val");
                            if (val != null) {
                                String v = val.toLowerCase();
                                if (v.contains("heading1") || v.contains("标题1")) headingLevel = 1;
                                else if (v.contains("heading2") || v.contains("标题2")) headingLevel = 2;
                                else if (v.contains("heading") || v.contains("标题")) headingLevel = 2;
                            }
                            break;
                        }
                        case "numPr":
                            bullet = true;
                            break;
                        case "t": {
                            String text = p.nextText();
                            if (text != null) {
                                if (inTable) tableRow.append(text);
                                else para.append(text);
                            }
                            break;
                        }
                        case "tab":
                            if (inParagraph && !inTable) para.append('\t');
                            break;
                        case "br":
                            if (inParagraph && !inTable) para.append('\n');
                            break;
                        case "tbl":
                            inTable = true;
                            break;
                        case "tr":
                            if (tableRow.length() > 0) tableRow.append('\n');
                            firstCell[0] = true;
                            break;
                        case "tc":
                            if (!firstCell[0]) tableRow.append("  |  ");
                            firstCell[0] = false;
                            break;
                        default:
                            break;
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String tag = localName(p);
                    if ("p".equals(tag) && inParagraph) {
                        if (inTable) {
                            tableRow.append(para.toString().trim());
                        } else {
                            String text = para.toString().trim();
                            if (!text.isEmpty()) {
                                if (headingLevel == 1) blocks.add(new TextSource.Block(text, TextSource.H1));
                                else if (headingLevel == 2) blocks.add(new TextSource.Block(text, TextSource.H2));
                                else if (bullet) blocks.add(new TextSource.Block(text, TextSource.BULLET));
                                else blocks.add(new TextSource.Block(text, TextSource.BODY));
                            } else {
                                blocks.add(new TextSource.Block("", TextSource.SPACER));
                            }
                        }
                        inParagraph = false;
                    } else if ("tbl".equals(tag)) {
                        inTable = false;
                        String table = tableRow.toString().trim();
                        if (!table.isEmpty()) {
                            for (String line : table.split("\n")) {
                                if (!line.trim().isEmpty()) {
                                    blocks.add(new TextSource.Block(line.trim(), TextSource.CODE));
                                }
                            }
                            blocks.add(new TextSource.Block("", TextSource.SPACER));
                        }
                    }
                }
                event = p.next();
            }
        } catch (Exception e) {
            throw new IOException("解析 Word 文档失败：" + e.getMessage());
        }
        if (blocks.isEmpty()) blocks.add(new TextSource.Block("（文档没有可提取的文字）", TextSource.BODY));
        return new TextSource(name, blocks);
    }

    // ---------------- xlsx ----------------

    private static PrintDoc parseXlsx(Map<String, byte[]> entries, String name) throws IOException {
        List<String> shared = new ArrayList<>();
        byte[] sst = entries.get("xl/sharedStrings.xml");
        if (sst != null) {
            try {
                XmlPullParser p = parser(sst);
                StringBuilder current = null;
                int event = p.getEventType();
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        String tag = localName(p);
                        if ("si".equals(tag)) current = new StringBuilder();
                        else if ("t".equals(tag) && current != null) {
                            String t = p.nextText();
                            if (t != null) current.append(t);
                        }
                    } else if (event == XmlPullParser.END_TAG && "si".equals(localName(p))) {
                        if (current != null) shared.add(current.toString());
                        current = null;
                    }
                    event = p.next();
                }
            } catch (Exception ignored) {
            }
        }

        String sheetPath = null;
        for (String key : entries.keySet()) {
            if (key.startsWith("xl/worksheets/sheet") && key.endsWith(".xml")) {
                sheetPath = key;
                break;
            }
        }
        if (sheetPath == null) throw new IOException("工作簿中没有工作表");

        List<String[]> rows = new ArrayList<>();
        try {
            XmlPullParser p = parser(entries.get(sheetPath));
            Map<Integer, String> current = null;
            int maxCol = 0;
            int event = p.getEventType();
            while (event != XmlPullParser.END_DOCUMENT && rows.size() < 2000) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = localName(p);
                    if ("row".equals(tag)) {
                        current = new HashMap<>();
                    } else if ("c".equals(tag) && current != null) {
                        String ref = attr(p, "r");
                        String type = attr(p, "t");
                        int col = columnIndex(ref);
                        String value = "";
                        if ("inlineStr".equals(type)) {
                            value = readInline(p);
                        } else {
                            String raw = readValue(p);
                            if ("s".equals(type)) {
                                try {
                                    int idx = Integer.parseInt(raw.trim());
                                    if (idx >= 0 && idx < shared.size()) value = shared.get(idx);
                                } catch (Exception ignored) {
                                }
                            } else {
                                value = raw;
                            }
                        }
                        current.put(col, value);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (event == XmlPullParser.END_TAG && "row".equals(localName(p))) {
                    if (current != null) {
                        String[] arr = new String[maxCol + 1];
                        for (int i = 0; i <= maxCol; i++) arr[i] = current.containsKey(i) ? current.get(i) : "";
                        rows.add(arr);
                    }
                    current = null;
                }
                event = p.next();
            }
        } catch (Exception e) {
            throw new IOException("解析 Excel 失败：" + e.getMessage());
        }

        if (rows.isEmpty()) throw new IOException("工作表是空的");
        // 列数过多时截断，保证可读
        int limit = 12;
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            if (r.length > limit) {
                String[] cut = new String[limit];
                System.arraycopy(r, 0, cut, 0, limit);
                rows.set(i, cut);
            }
        }
        return new GridSource(name, rows);
    }

    private static String readInline(XmlPullParser p) throws Exception {
        StringBuilder sb = new StringBuilder();
        int depth = 1;
        while (depth > 0) {
            int ev = p.next();
            if (ev == XmlPullParser.START_TAG) {
                depth++;
                if ("t".equals(localName(p))) {
                    String t = p.nextText();
                    if (t != null) sb.append(t);
                    depth--;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                depth--;
            } else if (ev == XmlPullParser.END_DOCUMENT) {
                break;
            }
        }
        return sb.toString();
    }

    private static String readValue(XmlPullParser p) throws Exception {
        StringBuilder sb = new StringBuilder();
        int depth = 1;
        while (depth > 0) {
            int ev = p.next();
            if (ev == XmlPullParser.START_TAG) {
                depth++;
                if ("v".equals(localName(p))) {
                    String t = p.nextText();
                    if (t != null) sb.append(t);
                    depth--;
                }
            } else if (ev == XmlPullParser.END_TAG) {
                depth--;
            } else if (ev == XmlPullParser.END_DOCUMENT) {
                break;
            }
        }
        return sb.toString();
    }

    private static int columnIndex(String ref) {
        if (ref == null || ref.isEmpty()) return 0;
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') col = col * 26 + (c - 'A' + 1);
            else if (c >= 'a' && c <= 'z') col = col * 26 + (c - 'a' + 1);
            else break;
        }
        return Math.max(0, col - 1);
    }

    // ---------------- pptx ----------------

    private static PrintDoc parsePptx(Map<String, byte[]> entries, String name) throws IOException {
        List<String> slideKeys = new ArrayList<>();
        for (String key : entries.keySet()) {
            if (key.startsWith("ppt/slides/slide") && key.endsWith(".xml")) slideKeys.add(key);
        }
        Collections.sort(slideKeys, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return slideNumber(a) - slideNumber(b);
            }
        });
        if (slideKeys.isEmpty()) throw new IOException("演示文稿中没有幻灯片");

        List<TextSource.Block> blocks = new ArrayList<>();
        int index = 0;
        for (String key : slideKeys) {
            index++;
            List<String> texts = new ArrayList<>();
            try {
                XmlPullParser p = parser(entries.get(key));
                int event = p.getEventType();
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && "t".equals(localName(p))) {
                        String t = p.nextText();
                        if (t != null && !t.trim().isEmpty()) texts.add(t.trim());
                    }
                    event = p.next();
                }
            } catch (Exception ignored) {
            }
            blocks.add(new TextSource.Block("第 " + index + " 页", TextSource.H2));
            if (texts.isEmpty()) {
                blocks.add(new TextSource.Block("（本页没有文字）", TextSource.QUOTE));
            } else {
                blocks.add(new TextSource.Block(texts.get(0), TextSource.H1));
                for (int i = 1; i < texts.size(); i++) {
                    blocks.add(new TextSource.Block(texts.get(i), TextSource.BULLET));
                }
            }
            if (index < slideKeys.size()) blocks.add(new TextSource.Block("", TextSource.PAGE_BREAK));
        }
        return new TextSource(name, blocks);
    }

    private static int slideNumber(String key) {
        try {
            int start = key.lastIndexOf("slide") + 5;
            int end = key.indexOf(".xml", start);
            return Integer.parseInt(key.substring(start, end));
        } catch (Exception e) {
            return 0;
        }
    }
}
