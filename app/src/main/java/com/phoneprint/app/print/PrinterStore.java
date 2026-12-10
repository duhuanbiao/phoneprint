package com.phoneprint.app.print;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 已保存的打印机与当前选中设备。 */
public class PrinterStore {

    private static final String PREF = "phoneprint_printers";
    private static final String KEY_LIST = "list";
    private static final String KEY_CURRENT = "current";

    private final SharedPreferences prefs;

    public PrinterStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public List<Printer> all() {
        List<Printer> out = new ArrayList<>();
        String raw = prefs.getString(KEY_LIST, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Printer.fromJson(o));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void save(List<Printer> printers) {
        JSONArray arr = new JSONArray();
        for (Printer p : printers) arr.put(p.toJson());
        prefs.edit().putString(KEY_LIST, arr.toString()).apply();
    }

    public void add(Printer p) {
        if (p == null || p.host == null) return;
        if (p.id == null || p.id.isEmpty()) p.id = Printer.key(p.host, p.port);
        List<Printer> list = all();
        for (int i = 0; i < list.size(); i++) {
            Printer existing = list.get(i);
            if (existing.id.equals(p.id) || (existing.host.equals(p.host) && existing.port == p.port)) {
                String id = existing.id;
                list.set(i, p);
                p.id = id;
                save(list);
                return;
            }
        }
        list.add(p);
        save(list);
    }

    public void remove(String id) {
        List<Printer> list = all();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) list.remove(i);
        }
        save(list);
        if (id.equals(currentId())) {
            prefs.edit().remove(KEY_CURRENT).apply();
        }
    }

    public void updateRuntime(Printer p) {
        if (p == null) return;
        List<Printer> list = all();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(p.id)) {
                list.get(i).copyRuntimeFrom(p);
                save(list);
                return;
            }
        }
    }

    public String currentId() {
        return prefs.getString(KEY_CURRENT, "");
    }

    public Printer current() {
        String id = currentId();
        if (id == null || id.isEmpty()) return null;
        for (Printer p : all()) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    public void setCurrent(String id) {
        prefs.edit().putString(KEY_CURRENT, id == null ? "" : id).apply();
    }
}
