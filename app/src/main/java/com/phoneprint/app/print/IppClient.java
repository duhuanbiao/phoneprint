package com.phoneprint.app.print;

import com.phoneprint.app.core.PaperSize;
import com.phoneprint.app.core.PrintSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 最小但完整的 IPP/2.0 客户端：打印机属性查询与 PDF 直传打印。
 * 走标准 631 端口，兼容 AirPrint / Mopria / CUPS 打印机。
 */
public class IppClient {

    public static final int OP_PRINT_JOB = 0x0002;
    public static final int OP_VALIDATE_JOB = 0x0004;
    public static final int OP_GET_JOBS = 0x000A;
    public static final int OP_GET_PRINTER_ATTRIBUTES = 0x000B;

    private static final int TAG_OPERATION = 0x01;
    private static final int TAG_JOB = 0x02;
    private static final int TAG_END = 0x03;

    private static final int T_INTEGER = 0x21;
    private static final int T_BOOLEAN = 0x22;
    private static final int T_ENUM = 0x23;
    private static final int T_RESOLUTION = 0x32;
    private static final int T_RANGE = 0x33;
    private static final int T_TEXT = 0x41;
    private static final int T_NAME = 0x42;
    private static final int T_KEYWORD = 0x44;
    private static final int T_URI = 0x45;
    private static final int T_CHARSET = 0x47;
    private static final int T_LANGUAGE = 0x48;
    private static final int T_MIME = 0x49;

    public interface Progress {
        void onSent();
    }

    public static class Result {
        public boolean ok;
        public int status;
        public String statusMessage = "";
        public String hint = "";
        public String jobId = "";
        public int jobState = -1;
        public final Map<String, List<Object>> attrs = new HashMap<>();
        /** 按属性组分隔符切分，CUPS 多队列响应需要按组读取。 */
        public final List<Group> groups = new ArrayList<>();

        public List<String> list(String name) {
            List<String> out = new ArrayList<>();
            List<Object> raw = attrs.get(name);
            if (raw != null) {
                for (Object o : raw) {
                    if (o != null) out.add(String.valueOf(o));
                }
            }
            return out;
        }

        public String text(String name) {
            List<Object> raw = attrs.get(name);
            if (raw != null && !raw.isEmpty() && raw.get(0) != null) return String.valueOf(raw.get(0));
            return "";
        }

        public int integer(String name, int def) {
            List<Object> raw = attrs.get(name);
            if (raw != null && !raw.isEmpty() && raw.get(0) instanceof Integer) return (Integer) raw.get(0);
            return def;
        }

        public String friendlyError() {
            if (ok) return "";
            if (status < 0) {
                return hint == null || hint.isEmpty() ? "无法连接打印机" : hint;
            }
            String base = statusText(status);
            if (hint != null && !hint.isEmpty()) {
                return hint + "（" + base + "）";
            }
            if (!statusMessage.isEmpty()) return base + "：" + statusMessage;
            return base;
        }
    }

    private final Printer printer;
    private final int connectTimeout;
    private final int readTimeout;

    /** 一个 IPP 属性组（以 0x01–0x05 分隔）。 */
    public static class Group {
        public final int tag;
        public final LinkedHashMap<String, List<Object>> attrs = new LinkedHashMap<>();

        Group(int tag) {
            this.tag = tag;
        }

        public String text(String name) {
            List<Object> list = attrs.get(name);
            if (list == null || list.isEmpty() || list.get(0) == null) return "";
            return String.valueOf(list.get(0));
        }

        public int integer(String name, int def) {
            List<Object> list = attrs.get(name);
            if (list != null && !list.isEmpty() && list.get(0) instanceof Integer) {
                return (Integer) list.get(0);
            }
            return def;
        }
    }

    /** CUPS 服务器上的一条打印队列。 */
    public static class CupsQueue {
        public String name = "";
        public String uri = "";
        public String model = "";
        public int state = -1;

        public String path() {
            if (uri != null) {
                int scheme = uri.indexOf("://");
                if (scheme >= 0) {
                    int slash = uri.indexOf('/', scheme + 3);
                    if (slash >= 0) return uri.substring(slash);
                }
            }
            return "/printers/" + name;
        }

        public String display() {
            if (model != null && !model.isEmpty() && !model.equalsIgnoreCase(name)) {
                return name + "\n" + model;
            }
            return name;
        }
    }

    public IppClient(Printer printer) {
        this(printer, 6000, 90000);
    }

    public IppClient(Printer printer, int connectTimeout, int readTimeout) {
        this.printer = printer;
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    // ---------------- 公共操作 ----------------

    private String serverUrl() {
        return (printer.tls ? "https://" : "http://") + printer.host + ":" + printer.port + "/";
    }

    /**
     * 列出 CUPS 服务器上的打印队列（CUPS-Get-Printers，0x4001）。
     * 普通打印机不支持该操作，返回空列表。
     */
    public List<CupsQueue> cupsGetPrinters() {
        List<CupsQueue> queues = new ArrayList<>();
        Request r = new Request(0x4001, 7);
        r.beginServerOperation();
        r.name(T_NAME, "requesting-user-name", "PhonePrint");
        Result result = postUrl(serverUrl(), r.finish(), null);
        if (!result.ok) return queues;
        for (Group g : result.groups) {
            if (!g.attrs.containsKey("printer-name") && !g.attrs.containsKey("printer-uri-supported")) {
                continue;
            }
            CupsQueue q = new CupsQueue();
            q.name = g.text("printer-name");
            q.uri = g.text("printer-uri-supported");
            q.model = g.text("printer-make-and-model");
            q.state = g.integer("printer-state", -1);
            if (q.name.isEmpty() && q.uri.isEmpty()) continue;
            if (q.name.isEmpty()) q.name = q.path();
            queues.add(q);
        }
        return queues;
    }

    public Result getPrinterAttributes() {
        Request r = new Request(OP_GET_PRINTER_ATTRIBUTES, 1);
        r.beginOperation();
        r.name(T_NAME, "requesting-user-name", "PhonePrint");
        r.keyword("requested-attributes", "printer-name");
        r.keyword("requested-attributes", "printer-info");
        r.keyword("requested-attributes", "printer-location");
        r.keyword("requested-attributes", "printer-make-and-model");
        r.keyword("requested-attributes", "printer-state");
        r.keyword("requested-attributes", "printer-state-reasons");
        r.keyword("requested-attributes", "document-format-supported");
        r.keyword("requested-attributes", "document-format-default");
        r.keyword("requested-attributes", "media-supported");
        r.keyword("requested-attributes", "media-default");
        r.keyword("requested-attributes", "sides-supported");
        r.keyword("requested-attributes", "print-color-mode-supported");
        r.keyword("requested-attributes", "orientation-requested-supported");
        r.keyword("requested-attributes", "print-scaling-supported");
        r.keyword("requested-attributes", "printer-resolution-supported");
        r.keyword("requested-attributes", "ipp-versions-supported");
        return post(r.finish(), null);
    }

    public Result printPdf(File pdf, PrintSettings settings, String jobName, Progress progress) {        Request r = new Request(OP_PRINT_JOB, 2);
        r.beginOperation();
        r.name(T_NAME, "requesting-user-name", "PhonePrint");
        r.name(T_NAME, "job-name", jobName == null ? "PhonePrint" : jobName);
        r.mime("document-format", "application/pdf");

        r.tag(TAG_JOB);
        r.integer("copies", 1);
        applyJobAttributes(r, settings);

        r.tag(TAG_END);
        return post(r.bytes(), pdf);
    }

    public Result validate(PrintSettings settings) {
        Request r = new Request(OP_VALIDATE_JOB, 3);
        r.beginOperation();
        r.name(T_NAME, "requesting-user-name", "PhonePrint");
        r.mime("document-format", "application/pdf");
        r.tag(TAG_JOB);
        applyJobAttributes(r, settings);
        r.tag(TAG_END);
        return post(r.bytes(), null);
    }

    private void applyJobAttributes(Request r, PrintSettings s) {
        PaperSize paper = s.paper();
        boolean caps = printer != null && printer.capsLoaded;

        boolean mediaOk = !caps || printer.mediaSupported == null
                || containsIgnoreCase(printer.mediaSupported, paper.ippName);
        if (mediaOk) r.keyword("media", paper.ippName);

        String sides = "one-sided";
        if (s.duplex == PrintSettings.DUPLEX_LONG) sides = "two-sided-long-edge";
        else if (s.duplex == PrintSettings.DUPLEX_SHORT) sides = "two-sided-short-edge";
        boolean sidesOk = !caps || printer.sidesSupported == null
                || containsIgnoreCase(printer.sidesSupported, sides);
        if (sidesOk) r.keyword("sides", sides);

        String color = s.monochrome ? "monochrome" : "color";
        boolean colorOk = !caps || printer.colorModes == null
                || containsIgnoreCase(printer.colorModes, color);
        if (colorOk) r.keyword("print-color-mode", color);

        boolean scalingOk = !caps || printer.printScalingSupported == null
                || containsIgnoreCase(printer.printScalingSupported, "fit");
        if (s.scaleMode == PrintSettings.SCALE_FIT && scalingOk) r.keyword("print-scaling", "fit");

        int orient = s.orientation == PrintSettings.ORIENT_LANDSCAPE ? 4 : 3;
        if (s.orientation != PrintSettings.ORIENT_AUTO) {
            r.enumAttr("orientation-requested", orient);
        }

        if (s.quality >= PrintSettings.QUALITY_HIGH) {
            r.resolution("printer-resolution", 600, 600, 3);
        } else if (s.quality == PrintSettings.QUALITY_DRAFT) {
            r.resolution("printer-resolution", 300, 300, 3);
        }

        // 页码范围已经在生成 PDF 时裁剪，这里不再重复下发，避免页序错乱
    }

    private static boolean isSet(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        if (value == null) return false;
        for (String s : list) {
            if (s != null && s.equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    // ---------------- HTTP ----------------

    private Result post(byte[] head, File body) {
        return postUrl(printer.httpUrl(), head, body);
    }

    private Result postUrl(String urlText, byte[] head, File body) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlText);
            conn = (HttpURLConnection) url.openConnection();
            if (conn instanceof HttpsURLConnection) {
                HttpsURLConnection https = (HttpsURLConnection) conn;
                // 局域网打印机普遍使用自签名证书，这里仅对 IPP over TLS 放宽校验
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, new TrustManager[]{new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }}, new java.security.SecureRandom());
                https.setSSLSocketFactory(sc.getSocketFactory());
                https.setHostnameVerifier((hostname, session) -> true);
            }
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(connectTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setRequestProperty("Content-Type", "application/ipp");
            conn.setRequestProperty("Accept", "application/ipp");
            conn.setRequestProperty("User-Agent", "PhonePrint/1.0");
            conn.setRequestProperty("Connection", "close");

            long bodyLen = body == null ? 0 : body.length();
            int total = (int) (head.length + bodyLen);
            conn.setFixedLengthStreamingMode(total);

            try (OutputStream out = conn.getOutputStream()) {
                out.write(head);
                if (body != null) {
                    try (InputStream in = new FileInputStream(body)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                }
                out.flush();
            }

            int code = conn.getResponseCode();
            if (code >= 400) {
                Result r = new Result();
                r.ok = false;
                r.status = -code;
                r.hint = httpHint(code);
                return r;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[8192];
            int n;
            while ((n = in.read(tmp)) > 0) {
                buf.write(tmp, 0, n);
                if (buf.size() > 1024 * 1024) break;
            }
            in.close();
            return parse(buf.toByteArray());
        } catch (java.net.SocketTimeoutException e) {
            return fail("连接打印机超时，请确认打印机已开机并在同一网络");
        } catch (java.net.ConnectException e) {
            return fail("无法连接 " + printer.host + ":" + printer.port + "，请检查 IP 和网络");
        } catch (java.net.UnknownHostException e) {
            return fail("找不到打印机地址 " + printer.host);
        } catch (Exception e) {
            return fail("发送失败：" + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String httpHint(int code) {
        switch (code) {
            case 401:
            case 403:
                return "打印机拒绝访问，可能开启了访问控制";
            case 404:
                return "IPP 路径不正确，请在打印机设置里改路径（常见 /ipp/print）";
            case 405:
                return "打印机不接受 POST，请确认 IPP 端口（通常 631）";
            case 426:
                return "需要 HTTPS 连接，请启用 IPPS";
            case 500:
                return "打印机内部错误";
            default:
                return "打印机返回 HTTP " + code;
        }
    }

    private static Result fail(String hint) {
        Result r = new Result();
        r.ok = false;
        r.status = -1;
        r.hint = hint;
        return r;
    }

    // ---------------- 解析 ----------------

    public static Result parse(byte[] data) {
        Result result = new Result();
        if (data == null || data.length < 8) {
            result.ok = false;
            result.status = -1;
            result.hint = "打印机没有返回 IPP 数据，可能不是 IPP 端口";
            return result;
        }
        int major = data[0] & 0xFF;
        if (major != 0x01 && major != 0x02) {
            result.ok = false;
            result.status = -1;
            result.hint = "返回数据不是 IPP 协议，请检查 IPP 路径";
            return result;
        }
        result.status = ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
        result.ok = result.status <= 0x0001;

        int pos = 8;
        String last = null;
        Group current = null;
        while (pos < data.length) {
            int tag = data[pos++] & 0xFF;
            if (tag == TAG_END) break;
            if (tag < 0x10) {
                current = new Group(tag);
                result.groups.add(current);
                last = null;
                continue;
            }
            if (pos + 2 > data.length) break;
            int nameLen = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;
            if (pos + nameLen > data.length) break;
            String name = new String(data, pos, nameLen, StandardCharsets.UTF_8);
            pos += nameLen;
            if (pos + 2 > data.length) break;
            int valLen = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;
            if (pos + valLen > data.length) break;
            if (nameLen > 0) last = name;
            Object value = decodeValue(tag, data, pos, valLen);
            pos += valLen;
            if (last != null && value != null) {
                List<Object> list = result.attrs.get(last);
                if (list == null) {
                    list = new ArrayList<>();
                    result.attrs.put(last, list);
                }
                list.add(value);
                if (current != null) {
                    List<Object> grouped = current.attrs.get(last);
                    if (grouped == null) {
                        grouped = new ArrayList<>();
                        current.attrs.put(last, grouped);
                    }
                    grouped.add(value);
                }
            }
        }

        result.statusMessage = result.text("status-message");
        String jobId = result.text("job-id");
        if (!jobId.isEmpty()) result.jobId = jobId;
        else if (!result.text("job-uri").isEmpty()) result.jobId = result.text("job-uri");
        result.jobState = result.integer("job-state", -1);
        return result;
    }

    private static Object decodeValue(int tag, byte[] data, int offset, int length) {
        try {
            switch (tag) {
                case T_INTEGER:
                case T_ENUM:
                    if (length >= 4) {
                        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
                    }
                    return null;
                case T_BOOLEAN:
                    return length >= 1 && data[offset] != 0;
                case T_RANGE:
                    if (length >= 8) {
                        int lo = ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
                        int hi = ((data[offset + 4] & 0xFF) << 24) | ((data[offset + 5] & 0xFF) << 16)
                                | ((data[offset + 6] & 0xFF) << 8) | (data[offset + 7] & 0xFF);
                        return lo + "-" + hi;
                    }
                    return null;
                case T_RESOLUTION:
                    if (length >= 9) {
                        int x = ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
                        int y = ((data[offset + 4] & 0xFF) << 24) | ((data[offset + 5] & 0xFF) << 16)
                                | ((data[offset + 6] & 0xFF) << 8) | (data[offset + 7] & 0xFF);
                        return x + "x" + y;
                    }
                    return null;
                case T_TEXT:
                case T_NAME:
                case T_KEYWORD:
                case T_URI:
                case T_CHARSET:
                case T_LANGUAGE:
                case T_MIME:
                    return new String(data, offset, length, StandardCharsets.UTF_8);
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    public static String statusText(int status) {
        switch (status) {
            case 0x0000:
                return "打印任务已提交";
            case 0x0001:
                return "打印任务已提交（部分参数被替换）";
            case 0x0400:
                return "打印机拒绝了请求：参数错误";
            case 0x0401:
                return "打印机拒绝访问：没有权限";
            case 0x0402:
                return "打印机不支持这些打印参数";
            case 0x0403:
                return "打印机不支持该文件格式";
            case 0x0404:
                return "打印机拒绝该文档";
            case 0x0405:
                return "打印机上找不到该文档";
            case 0x0406:
                return "文档不可打印";
            case 0x0407:
                return "打印机要求身份验证";
            case 0x0408:
                return "任务与打印机状态冲突";
            case 0x040A:
                return "打印范围无效";
            case 0x0500:
                return "打印机内部错误";
            case 0x0501:
                return "打印机不支持该操作";
            case 0x0502:
                return "打印机忙，请稍后再试";
            case 0x0503:
                return "打印机当前不可用";
            case 0x0504:
                return "打印任务已取消";
            case 0x0505:
                return "打印机故障";
            case 0x0507:
                return "打印机队列已满";
            default:
                return "打印失败（IPP 0x" + Integer.toHexString(status) + "）";
        }
    }

    // ---------------- 请求编码 ----------------

    private class Request {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final int operation;
        private final int requestId;

        Request(int operation, int requestId) {
            this.operation = operation;
            this.requestId = requestId;
        }

        void beginOperation() {
            buffer.write(0x01);
            buffer.write(0x01);
            writeShort(operation);
            writeInt(requestId);
            buffer.write(TAG_OPERATION);
            strAttr(T_CHARSET, "attributes-charset", "utf-8");
            strAttr(T_LANGUAGE, "attributes-natural-language", "zh-cn");
            strAttr(T_URI, "printer-uri", printer.uri());
        }

        /** CUPS-Get-Printers 要求 printer-uri 指向服务器根路径。 */
        void beginServerOperation() {
            buffer.write(0x01);
            buffer.write(0x01);
            writeShort(operation);
            writeInt(requestId);
            buffer.write(TAG_OPERATION);
            strAttr(T_CHARSET, "attributes-charset", "utf-8");
            strAttr(T_LANGUAGE, "attributes-natural-language", "zh-cn");
            strAttr(T_URI, "printer-uri",
                    (printer.tls ? "ipps://" : "ipp://") + printer.host + ":" + printer.port + "/");
        }

        void tag(int tag) {
            buffer.write(tag);
        }

        void strAttr(int tag, String name, String value) {
            buffer.write(tag);
            writeName(name);
            byte[] v = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
            writeShort(v.length);
            buffer.write(v, 0, v.length);
        }

        void name(int tag, String name, String value) {
            strAttr(tag, name, value);
        }

        void keyword(String name, String value) {
            strAttr(T_KEYWORD, name, value);
        }

        void mime(String name, String value) {
            strAttr(T_MIME, name, value);
        }

        void integer(String name, int value) {
            buffer.write(T_INTEGER);
            writeName(name);
            writeShort(4);
            writeInt(value);
        }

        void enumAttr(String name, int value) {
            buffer.write(T_ENUM);
            writeName(name);
            writeShort(4);
            writeInt(value);
        }

        void resolution(String name, int x, int y, int units) {
            buffer.write(T_RESOLUTION);
            writeName(name);
            writeShort(9);
            writeInt(x);
            writeInt(y);
            buffer.write(units);
        }

        void pageRanges(String name, int[] pages0Based) {
            int start = pages0Based[0] + 1;
            int end = pages0Based[pages0Based.length - 1] + 1;
            buffer.write(T_RANGE);
            writeName(name);
            writeShort(8);
            writeInt(start);
            writeInt(end);
        }

        private void writeName(String name) {
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            writeShort(n.length);
            buffer.write(n, 0, n.length);
        }

        private void writeShort(int v) {
            buffer.write((v >> 8) & 0xFF);
            buffer.write(v & 0xFF);
        }

        private void writeInt(int v) {
            buffer.write((v >> 24) & 0xFF);
            buffer.write((v >> 16) & 0xFF);
            buffer.write((v >> 8) & 0xFF);
            buffer.write(v & 0xFF);
        }

        byte[] finish() {
            tag(TAG_END);
            return bytes();
        }

        byte[] bytes() {
            return buffer.toByteArray();
        }
    }

    // ---------------- 便捷探测 ----------------

    /** 尝试常见 IPP 路径，返回带能力集的打印机，失败返回 null。 */
    public static Printer probe(String host, int port, boolean tls) {
        String[] paths = {"/ipp/print", "/ipp", "/printers", "/"};
        for (String path : paths) {
            Printer probe = new Printer();
            probe.host = host;
            probe.port = port;
            probe.tls = tls;
            probe.path = path;
            try {
                Result r = new IppClient(probe, 2500, 6000).getPrinterAttributes();
                if (r.ok) {
                    enrich(probe, r);
                    return probe;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    public static void enrich(Printer printer, Result r) {
        String name = r.text("printer-name");
        if (!name.isEmpty()) printer.name = name;
        String model = r.text("printer-make-and-model");
        if (!model.isEmpty()) printer.model = model;
        String info = r.text("printer-info");
        if (printer.name == null || printer.name.isEmpty()) printer.name = info;
        String location = r.text("printer-location");
        if (!location.isEmpty()) printer.location = location;

        int state = r.integer("printer-state", -1);
        printer.online = state == 3 || state == 4 || state == -1;
        if (state == 3) printer.stateText = "就绪";
        else if (state == 4) printer.stateText = "打印中";
        else if (state == 5) printer.stateText = "已停止";
        else if (state >= 0) printer.stateText = "未知状态";

        List<String> formats = r.list("document-format-supported");
        if (!formats.isEmpty()) printer.formats = formats;
        List<String> media = r.list("media-supported");
        if (!media.isEmpty()) printer.mediaSupported = media;
        List<String> sides = r.list("sides-supported");
        if (!sides.isEmpty()) printer.sidesSupported = sides;
        List<String> colors = r.list("print-color-mode-supported");
        if (!colors.isEmpty()) printer.colorModes = colors;
        List<String> orientations = r.list("orientation-requested-supported");
        if (!orientations.isEmpty()) printer.orientations = orientations;
        List<String> scaling = r.list("print-scaling-supported");
        if (!scaling.isEmpty()) printer.printScalingSupported = scaling;
        printer.capsLoaded = true;
    }

    public static Map<String, String> summary(Result r) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("printer-name", r.text("printer-name"));
        map.put("printer-make-and-model", r.text("printer-make-and-model"));
        map.put("printer-state", String.valueOf(r.integer("printer-state", -1)));
        return map;
    }
}
