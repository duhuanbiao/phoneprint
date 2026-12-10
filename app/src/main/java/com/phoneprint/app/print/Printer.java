package com.phoneprint.app.print;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 一台可打印设备。 */
public class Printer {

    /** 连接方式：标准 IPP / IPPS。 */
    public static final int PROTO_IPP = 0;
    /** RAW 9100（JetDirect），由手机端驱动生成位流。 */
    public static final int PROTO_RAW_XQX = 1;

    /** RAW 驱动：XQX（M1132/M1136 等）。 */
    public static final int DRIVER_XQX = 0;
    /** RAW 驱动：ZJS（1018/1020/1022、P1005–P1008 等）。 */
    public static final int DRIVER_ZJS = 1;

    public String id;
    public String name;
    public String model = "";
    public String host;
    public int port = 631;
    public String path = "/ipp/print";
    public boolean tls = false;
    public String location = "";
    public String stateText = "";
    public boolean online = false;
    public boolean discovered = false;
    public long lastSeen = 0;
    public int protocol = PROTO_IPP;
    public int rawDriver = DRIVER_XQX;

    /** 能力集，来自 Get-Printer-Attributes，可能为空。 */
    public transient List<String> mediaSupported;
    public transient List<String> sidesSupported;
    public transient List<String> colorModes;
    public transient List<String> formats;
    public transient List<String> orientations;
    public transient List<String> printScalingSupported;
    public transient boolean capsLoaded = false;

    public String httpUrl() {
        return (tls ? "https://" : "http://") + host + ":" + port + path;
    }

    public String uri() {
        return (tls ? "ipps://" : "ipp://") + host + ":" + port + path;
    }

    public String displayName() {
        if (name != null && !name.trim().isEmpty()) return name.trim();
        if (model != null && !model.trim().isEmpty()) return model.trim();
        return host;
    }

    public boolean isRawXqx() {
        return protocol == PROTO_RAW_XQX;
    }

    public String protocolLabel() {
        if (protocol != PROTO_RAW_XQX) return "IPP";
        return rawDriver == DRIVER_ZJS ? "RAW 9100 · ZJS" : "RAW 9100 · XQX";
    }

    public String subtitle() {
        StringBuilder sb = new StringBuilder();
        if (protocol == PROTO_RAW_XQX) {
            sb.append(protocolLabel());
            sb.append(" · ").append(host);
            if (port != 9100) sb.append(':').append(port);
            return sb.toString();
        }
        if (model != null && !model.trim().isEmpty() && !model.equals(name)) sb.append(model.trim());
        if (sb.length() > 0) sb.append(" · ");
        sb.append(host);
        if (port != 631) sb.append(':').append(port);
        return sb.toString();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("model", model);
            o.put("host", host);
            o.put("port", port);
            o.put("path", path);
            o.put("tls", tls);
            o.put("location", location);
            o.put("lastSeen", lastSeen);
            o.put("protocol", protocol);
            o.put("rawDriver", rawDriver);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Printer fromJson(JSONObject o) {
        Printer p = new Printer();
        p.id = o.optString("id", "");
        p.name = o.optString("name", "");
        p.model = o.optString("model", "");
        p.host = o.optString("host", "");
        p.port = o.optInt("port", 631);
        p.path = o.optString("path", "/ipp/print");
        p.tls = o.optBoolean("tls", false);
        p.location = o.optString("location", "");
        p.lastSeen = o.optLong("lastSeen", 0);
        p.protocol = o.optInt("protocol", PROTO_IPP);
        p.rawDriver = o.optInt("rawDriver", DRIVER_XQX);
        if (p.id == null || p.id.isEmpty()) p.id = p.host + ":" + p.port;
        return p;
    }

    public static String key(String host, int port) {
        return host + ":" + port;
    }

    public void copyRuntimeFrom(Printer other) {
        if (other == null) return;
        if (other.name != null && !other.name.isEmpty()) name = other.name;
        if (other.model != null && !other.model.isEmpty()) model = other.model;
        if (other.location != null && !other.location.isEmpty()) location = other.location;
        stateText = other.stateText;
        online = other.online;
        mediaSupported = other.mediaSupported;
        sidesSupported = other.sidesSupported;
        colorModes = other.colorModes;
        formats = other.formats;
        orientations = other.orientations;
        printScalingSupported = other.printScalingSupported;
        capsLoaded = other.capsLoaded;
        lastSeen = System.currentTimeMillis();
    }

    public List<String> safeFormats() {
        return formats == null ? new ArrayList<String>() : formats;
    }
}
