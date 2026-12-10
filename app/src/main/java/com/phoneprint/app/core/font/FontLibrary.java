package com.phoneprint.app.core.font;

import android.content.Context;
import android.graphics.Typeface;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 内置字体管理：把 assets/fonts 下的字体按文档里写的字体名精确对应。
 *
 * <p>原则：文档写的是宋体就渲染宋体，写微软雅黑就渲染微软雅黑，不用系统默认字体兜底。
 * 只有文档里确实没写字体（或写了我们没收录的生僻字体）时，才按中文默认的宋体处理。
 *
 * <p>Word 与 PowerPoint 共用这一套映射：PPT 的 rPr 里 latin/ea 都是同一个字体名，
 * 主题字体（+mn-ea / +mj-lt）则由调用方先解析成实际名字再传进来。
 */
public final class FontLibrary {

    private static final String TAG = "FontLibrary";
    private static final String DIR = "fonts";

    /** 逻辑字体名 -> assets 文件名 */
    private static final Map<String, String> FILES = new HashMap<>();
    /** 文档里可能出现的别名（大小写、中英文、空格），全部指回逻辑名 */
    private static final Map<String, String> ALIASES = new HashMap<>();
    /** 中文正文默认字体（Word/PPT 中文默认都是宋体） */
    private static final String BODY = "simsun";

    static {
        FILES.put("simsun", "simsun.ttf");
        FILES.put("nsimsun", "nsimsun.ttf");
        FILES.put("simhei", "simhei.ttf");
        FILES.put("simkai", "simkai.ttf");
        FILES.put("simfang", "simfang.ttf");
        FILES.put("msyh", "msyh.ttf");
        FILES.put("msyhbd", "msyhbd.ttf");
        FILES.put("dengxian", "deng.ttf");

        put("simsun", "宋体", "simsun", "songti", "song", "stsong", "宋体-简", "新宋体简体");
        put("nsimsun", "新宋体", "nsimsun", "nsimsun-ext");
        put("simhei", "黑体", "simhei", "heiti", "stheiti", "黑体-简");
        put("simkai", "楷体", "simkai", "kaiti", "stkaiti", "楷体-简", "楷体_gb2312", "楷体gb2312");
        put("simfang", "仿宋", "simfang", "fangsong", "stfangsong", "仿宋_gb2312", "仿宋gb2312");
        put("msyh", "微软雅黑", "microsoftyahei", "microsoftyaheiui", "msyh", "yahei",
                "microsoftyaheiui", "微软雅黑ui");
        put("msyhbd", "微软雅黑bold", "microsoftyaheibold", "msyhbd", "微软雅黑粗体");
        put("dengxian", "等线", "dengxian", "dengxianlight", "dengxianbold");
    }

    private static void put(String key, String... names) {
        for (String n : names) {
            ALIASES.put(norm(n), key);
        }
    }

    /** 归一化：去掉空格、连字符、下划线，统一小写，便于宽松匹配 */
    private static String norm(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.ROOT)
                .replace(" ", "")
                .replace("-", "")
                .replace("_", "")
                .replace("（", "")
                .replace("）", "")
                .replace("(", "")
                .replace(")", "");
    }

    private static volatile FontLibrary shared;

    /** 全局单例：Word 与 PPT 解析同一个文档时不必各自解压一遍字体。 */
    public static FontLibrary get(Context context) {
        FontLibrary lib = shared;
        if (lib == null) {
            synchronized (FontLibrary.class) {
                lib = shared;
                if (lib == null) {
                    lib = new FontLibrary(context.getApplicationContext());
                    shared = lib;
                }
            }
        }
        return lib;
    }

    private final Context app;
    /** 已加载的字体，避免重复解析（解析一次几百毫秒） */
    private final Map<String, Typeface> cache = new HashMap<>();
    private File fontDir;

    private FontLibrary(Context context) {
        this.app = context;
    }

    /** 把字体从 assets 解到私有目录（Typeface.createFromFile 不能直接读 assets）。 */
    private void ensureExtracted() {
        if (fontDir != null && fontDir.isDirectory()) return;
        File dir = new File(app.getFilesDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            Log.w(TAG, "无法创建字体目录");
            return;
        }
        for (String file : FILES.values()) {
            File out = new File(dir, file);
            if (out.exists() && out.length() > 0) continue;
            try (InputStream in = app.getAssets().open(DIR + "/" + file);
                 FileOutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            } catch (Exception e) {
                Log.w(TAG, "解压字体失败: " + file, e);
            }
        }
        fontDir = dir;
    }

    /**
     * 按文档里写的字体名取字体。
     *
     * @param name 文档声明的字体名（可能是中文名、英文名或带粗细后缀）
     * @param bold 是否加粗
     * @return 命中的字体；文档没写或没收录时返回宋体
     */
    public Typeface resolve(String name, boolean bold) {
        ensureExtracted();
        String key = match(name);
        if (key == null) key = BODY;

        // 雅黑/等线有独立粗体文件，优先用它，避免合成粗体的糊边
        if (bold) {
            if ("msyh".equals(key) && FILES.containsKey("msyhbd")) key = "msyhbd";
        }
        Typeface tf = load(key);
        if (tf == null && !BODY.equals(key)) tf = load(BODY);
        if (tf == null) return Typeface.SERIF;
        return bold && !"msyhbd".equals(key)
                ? Typeface.create(tf, Typeface.BOLD)
                : tf;
    }

    /** 把文档里的字体名匹配到逻辑名；匹配不到返回 null */
    private String match(String name) {
        String n = norm(name);
        if (n.isEmpty()) return null;
        String direct = ALIASES.get(n);
        if (direct != null) return direct;
        // 宽松匹配：包含关系（例如 "宋体(正文)"、"Microsoft YaHei Bold"）
        for (Map.Entry<String, String> e : ALIASES.entrySet()) {
            String alias = e.getKey();
            if (alias.length() >= 2 && n.contains(alias)) return e.getValue();
        }
        return null;
    }

    /**
     * 该字体是否属于东亚字族（用于 Word 的行高公式：东亚字体按 1.3×(asc-desc) 计算）。
     * 收录的字体全部是中日韩字体，命中即返回 true；未收录的按字体名特征判断。
     */
    public boolean isEastAsian(String name) {
        if (name == null) return false;
        if (match(name) != null) return true;
        String n = name.toLowerCase(Locale.ROOT);
        if (n.matches(".*[\\u4e00-\\u9fff].*")) return true;
        for (String k : new String[]{"song", "hei", "kai", "fang", "ming", "yahei",
                "gothic", "mincho", "batang", "deng", "pingfang", "hiragino"}) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    private Typeface load(String key) {
        Typeface cached = cache.get(key);
        if (cached != null) return cached;
        String file = FILES.get(key);
        if (file == null || fontDir == null) return null;
        File f = new File(fontDir, file);
        if (!f.isFile()) return null;
        try {
            Typeface tf = Typeface.createFromFile(f);
            cache.put(key, tf);
            Log.i(TAG, "加载字体 " + key + " <- " + file);
            return tf;
        } catch (Exception e) {
            Log.w(TAG, "加载字体失败: " + file, e);
            return null;
        }
    }

    /** 文档完全没声明字体时用的正文字体 */
    public Typeface body() {
        ensureExtracted();
        Typeface tf = load(BODY);
        return tf != null ? tf : Typeface.SERIF;
    }
}
