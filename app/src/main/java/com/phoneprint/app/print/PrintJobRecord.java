package com.phoneprint.app.print;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 打印记录。 */
public class PrintJobRecord {

    public String id;
    public String name;
    public String printerName;
    public String printerHost;
    public int pages;
    public int copies;
    public String paper = "";
    public boolean ok;
    public String message = "";
    public long time;
    public String remoteJobId = "";

    public String timeText() {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(time));
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("printerName", printerName);
            o.put("printerHost", printerHost);
            o.put("pages", pages);
            o.put("copies", copies);
            o.put("paper", paper);
            o.put("ok", ok);
            o.put("message", message);
            o.put("time", time);
            o.put("remoteJobId", remoteJobId);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static PrintJobRecord fromJson(JSONObject o) {
        PrintJobRecord r = new PrintJobRecord();
        r.id = o.optString("id");
        r.name = o.optString("name");
        r.printerName = o.optString("printerName");
        r.printerHost = o.optString("printerHost");
        r.pages = o.optInt("pages");
        r.copies = o.optInt("copies", 1);
        r.paper = o.optString("paper");
        r.ok = o.optBoolean("ok");
        r.message = o.optString("message");
        r.time = o.optLong("time");
        r.remoteJobId = o.optString("remoteJobId");
        return r;
    }

    public static class Store {
        private static final String PREF = "phoneprint_jobs";
        private static final String KEY = "jobs";
        private final SharedPreferences prefs;

        public Store(Context context) {
            prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        }

        public List<PrintJobRecord> all() {
            List<PrintJobRecord> out = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(prefs.getString(KEY, "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) out.add(PrintJobRecord.fromJson(o));
                }
            } catch (Exception ignored) {
            }
            return out;
        }

        public void add(PrintJobRecord record) {
            List<PrintJobRecord> list = all();
            list.add(0, record);
            while (list.size() > 100) list.remove(list.size() - 1);
            save(list);
        }

        public void clear() {
            prefs.edit().putString(KEY, "[]").apply();
        }

        private void save(List<PrintJobRecord> list) {
            JSONArray arr = new JSONArray();
            for (PrintJobRecord r : list) arr.put(r.toJson());
            prefs.edit().putString(KEY, arr.toString()).apply();
        }
    }
}
