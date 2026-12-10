package com.phoneprint.app.core.pptx;

import android.graphics.Color;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;

/**
 * PPTX 的 XML 读取小工具。
 *
 * <p>DrawingML 与 WordprocessingML 的单位语义不同，这里集中处理：
 * <ul>
 *   <li>EMU：1 pt = 12700 EMU（DrawingML 的 xfrm / 边距都用它）</li>
 *   <li>百分之一磅：sz="1800" 即 18pt</li>
 *   <li>百分之一度：rot="5400000" 即 90°</li>
 *   <li>百分数：spcPct val="120000" 即 120%</li>
 * </ul>
 */
final class PptXml {

    static final float EMU_PER_PT = 12700f;

    private PptXml() {
    }

    static XmlPullParser open(byte[] data) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        p.setInput(new ByteArrayInputStream(data), "UTF-8");
        return p;
    }

    /** 去掉 p:/a:/r: 等前缀，只看本地名。 */
    static String local(String name) {
        if (name == null) return "";
        int i = name.indexOf(':');
        return i < 0 ? name : name.substring(i + 1);
    }

    static String local(XmlPullParser p) {
        return local(p.getName());
    }

    /** 取属性。优先尝试无前缀名，再按 "前缀:名字" 模糊匹配（兼容不同命名空间前缀）。 */
    static String attr(XmlPullParser p, String name) {
        String v = p.getAttributeValue(null, name);
        if (v != null) return v;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String n = p.getAttributeName(i);
            if (n != null && (n.equals(name) || n.endsWith(":" + name))) {
                return p.getAttributeValue(i);
            }
        }
        return null;
    }

    static float emu(XmlPullParser p, String name, float def) {
        String v = attr(p, name);
        if (v == null || v.isEmpty()) return def;
        try {
            return Float.parseFloat(v.trim()) / EMU_PER_PT;
        } catch (Exception e) {
            return def;
        }
    }

    static float emuStr(String v, float def) {
        if (v == null || v.isEmpty()) return def;
        try {
            return Float.parseFloat(v.trim()) / EMU_PER_PT;
        } catch (Exception e) {
            return def;
        }
    }

    /** sz="1800" → 18pt */
    static float hundredthsToPt(String v, float def) {
        if (v == null || v.isEmpty()) return def;
        try {
            return Float.parseFloat(v.trim()) / 100f;
        } catch (Exception e) {
            return def;
        }
    }

    static float percent(String v, float def) {
        if (v == null || v.isEmpty()) return def;
        try {
            return Float.parseFloat(v.trim()) / 100000f;
        } catch (Exception e) {
            return def;
        }
    }

    static boolean bool(XmlPullParser p, String name, boolean def) {
        String v = attr(p, name);
        if (v == null) return def;
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    static int intAttr(XmlPullParser p, String name, int def) {
        String v = attr(p, name);
        if (v == null || v.isEmpty()) return def;
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** DrawingML 颜色：#RRGGBB，或 6 位简写。解析不出返回 -1。 */
    static int rgb(String v) {
        if (v == null) return -1;
        String s = v.trim();
        if (s.length() != 6) return -1;
        try {
            return 0xFF000000 | (int) Long.parseLong(s, 16);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 按比例调亮/调暗，用于 lumMod / shade / tint 的近似。 */
    static int scaleColor(int color, float factor, int add) {
        int a = (color >>> 24) & 0xFF;
        int r = Math.round(((color >> 16) & 0xFF) * factor) + add;
        int g = Math.round(((color >> 8) & 0xFF) * factor) + add;
        int b = Math.round((color & 0xFF) * factor) + add;
        return (a << 24) | (clamp8(r) << 16) | (clamp8(g) << 8) | clamp8(b);
    }

    private static int clamp8(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    static int withAlpha(int color, float alpha) {
        int a = Math.round(((color >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    /** 解析 a:prstDash 的值到 DashPathEffect 的档位：0 实线 1 虚线 2 点线 3 点划线。 */
    static int dashOf(String v) {
        if (v == null) return 0;
        switch (v) {
            case "dash":
            case "sysDash":
            case "lgDash":
            case "dashDot":
            case "lgDashDot":
            case "lgDashDotDot":
            case "sysDashDot":
            case "sysDashDotDot":
                return 1;
            case "dot":
            case "sysDot":
                return 2;
            default:
                return 0;
        }
    }

    /** 不透明度的默认白，用于「继承但没有明确颜色」的兜底。 */
    static int ink() {
        return Color.rgb(0, 0, 0);
    }

    /** 判断这个 tag 是否是填充类节点（绘制时用来跳过）。 */
    static boolean isFillTag(String tag) {
        return "solidFill".equals(tag) || "gradFill".equals(tag) || "noFill".equals(tag)
                || "blipFill".equals(tag) || "pattFill".equals(tag) || "grpFill".equals(tag);
    }
}
