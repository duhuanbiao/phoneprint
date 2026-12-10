package com.phoneprint.app.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 一次打印任务的全部可调参数。 */
public class PrintSettings {

    public static final int ORIENT_AUTO = 0;
    public static final int ORIENT_PORTRAIT = 1;
    public static final int ORIENT_LANDSCAPE = 2;

    public static final int SCALE_FIT = 0;
    public static final int SCALE_ACTUAL = 1;
    public static final int SCALE_PERCENT = 2;

    public static final int DUPLEX_SIMPLEX = 0;
    public static final int DUPLEX_LONG = 1;
    public static final int DUPLEX_SHORT = 2;

    public static final int QUALITY_DRAFT = 0;
    public static final int QUALITY_NORMAL = 1;
    public static final int QUALITY_HIGH = 2;

    public int copies = 1;
    /** 空表示全部；否则形如 "1-3,5,8" */
    public String range = "";
    public String paperId = "a4";
    public int orientation = ORIENT_AUTO;
    public int scaleMode = SCALE_FIT;
    public int scalePercent = 100;
    public boolean monochrome = false;
    public int duplex = DUPLEX_SIMPLEX;
    public int quality = QUALITY_NORMAL;
    public float marginMm = 6.35f;
    /**
     * 每张纸上放几页内容（N-up）。1 表示一页一张，2/4/6 用于讲义打印。
     * 只对固定版式的来源（PDF / PPT / 图片）生效；可重排的文本不需要它。
     */
    public int perSheet = 1;

    public PaperSize paper() {
        return PaperSize.byId(paperId);
    }

    public PrintSettings copy() {
        PrintSettings s = new PrintSettings();
        s.copies = copies;
        s.range = range;
        s.paperId = paperId;
        s.orientation = orientation;
        s.scaleMode = scaleMode;
        s.scalePercent = scalePercent;
        s.monochrome = monochrome;
        s.duplex = duplex;
        s.quality = quality;
        s.marginMm = marginMm;
        s.perSheet = perSheet;
        return s;
    }

    /** 把 "1-3,5" 解析成 0 基下标；无法解析时返回全部页。 */
    public int[] resolvePages(int pageCount) {
        if (pageCount <= 0) return new int[0];
        List<Integer> list = new ArrayList<>();
        String r = range == null ? "" : range.trim();
        if (r.isEmpty()) {
            for (int i = 0; i < pageCount; i++) list.add(i);
        } else {
            for (String part : r.split("[,，]")) {
                String seg = part.trim();
                if (seg.isEmpty()) continue;
                int dash = seg.indexOf('-');
                try {
                    if (dash > 0) {
                        int a = Integer.parseInt(seg.substring(0, dash).trim());
                        int b = Integer.parseInt(seg.substring(dash + 1).trim());
                        if (a > b) {
                            int t = a;
                            a = b;
                            b = t;
                        }
                        for (int i = a; i <= b; i++) {
                            if (i >= 1 && i <= pageCount && !list.contains(i - 1)) list.add(i - 1);
                        }
                    } else {
                        int a = Integer.parseInt(seg);
                        if (a >= 1 && a <= pageCount && !list.contains(a - 1)) list.add(a - 1);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            // 注意：这里不能回退成“全部页”。用户写了范围却解析不出有效页时，
            // 静默打印整份是危险的（例如只想打第 5 页，实际印出全部）。
            // 由调用方依据空结果给出明确提示。
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    public static boolean isValidRange(int pageCount, String text) {
        if (text == null || text.trim().isEmpty()) return true;
        String raw = text.trim();
        for (String part : raw.split("[,，]")) {
            String seg = part.trim();
            if (seg.isEmpty()) return false;
            if (!seg.matches("\\d+(-\\d+)?")) return false;
            String[] bounds = seg.split("-");
            try {
                int a = Integer.parseInt(bounds[0]);
                int b = bounds.length > 1 ? Integer.parseInt(bounds[1]) : a;
                if (a < 1 || b < 1 || a > pageCount || b > pageCount) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    public String rangeLabel(int pageCount) {
        if (range == null || range.trim().isEmpty()) return "全部";
        return range.trim();
    }

    public String orientationLabel() {
        switch (orientation) {
            case ORIENT_PORTRAIT:
                return "纵向";
            case ORIENT_LANDSCAPE:
                return "横向";
            default:
                return "自动";
        }
    }

    public String duplexLabel() {
        switch (duplex) {
            case DUPLEX_LONG:
                return "长边翻转";
            case DUPLEX_SHORT:
                return "短边翻转";
            default:
                return "单面";
        }
    }

    public String scaleLabel() {
        switch (scaleMode) {
            case SCALE_ACTUAL:
                return "实际大小";
            case SCALE_PERCENT:
                return scalePercent + "%";
            default:
                return "适合纸张";
        }
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("copies", copies);
            o.put("range", range);
            o.put("paperId", paperId);
            o.put("orientation", orientation);
            o.put("scaleMode", scaleMode);
            o.put("scalePercent", scalePercent);
            o.put("monochrome", monochrome);
            o.put("duplex", duplex);
            o.put("quality", quality);
            o.put("marginMm", marginMm);
            o.put("perSheet", perSheet);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static PrintSettings fromJson(JSONObject o) {
        PrintSettings s = new PrintSettings();
        if (o == null) return s;
        s.copies = Math.max(1, o.optInt("copies", 1));
        s.range = o.optString("range", "");
        s.paperId = o.optString("paperId", "a4");
        s.orientation = o.optInt("orientation", ORIENT_AUTO);
        s.scaleMode = o.optInt("scaleMode", SCALE_FIT);
        s.scalePercent = o.optInt("scalePercent", 100);
        s.monochrome = o.optBoolean("monochrome", false);
        s.duplex = o.optInt("duplex", DUPLEX_SIMPLEX);
        s.quality = o.optInt("quality", QUALITY_NORMAL);
        s.marginMm = (float) o.optDouble("marginMm", 6.35);
        s.perSheet = Math.max(1, o.optInt("perSheet", 1));
        return s;
    }
}
