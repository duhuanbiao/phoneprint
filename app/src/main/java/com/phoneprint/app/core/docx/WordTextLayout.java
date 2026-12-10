package com.phoneprint.app.core.docx;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.UnderlineSpan;

import java.util.ArrayList;
import java.util.List;

/**
 * 按 Word（ECMA-376 / 东亚版式）的规则排一段中文文本。
 *
 * <p>为什么不用 StaticLayout：它按 UAX#14 断行，全角标点固定占满 1 em、
 * 不与相邻字符做任何压缩，也不在中西文之间加间距。中文 Word 文档因此
 * 每行会少排一个字，整篇行数比原文档多。
 *
 * <p>Word 的规则（均以 Word 导出的 PDF 逐字实测校准，14pt 等线 / 行宽 415.3pt）：
 * <ul>
 *   <li>汉字 1 em；数字/拉丁按其字体宽度；</li>
 *   <li>汉字与数字/拉丁之间自动加 1/4 em（autoSpaceDE / autoSpaceDN）；</li>
 *   <li>全角标点字形只占左半格，右半格空白可压缩，最多压到 1/2 em
 *       （characterSpacingControl = compressPunctuation）；</li>
 *   <li>一行排不下时先压标点，压完仍超出才折行；行末标点允许悬挂；</li>
 *   <li>避头尾：收尾标点不出现在行首，起始标点不出现在行尾。</li>
 * </ul>
 *
 * <p>排版坐标单位是 pt，与调用方（外层 Canvas 负责缩放到像素）一致。
 */
final class WordTextLayout {

    private static final String PUNCT_END = "，。、；：！？";
    private static final String PUNCT_CLOSE = "）》」』】";
    private static final String PUNCT_OPEN = "（《「『【";
    /**
     * 弯引号：Word 把它们压得更狠（实测 “ 、” 可从 12pt 压到 4.27pt，
     * 即压掉约 2/3 em），因为引号字形本身就只占一小条。
     */
    private static final String QUOTE_CHARS = "“”‘’";
    /**
     * 单个标点最多能压掉的字宽比例。
     * Word 实测：单标点行缺口 5.9pt 也能靠一个逗号吸收（≈0.42 em），
     * 所以上限取 0.42 em（14pt 时 5.9pt）。取 1/2 会压过头。
     */
    private static final float PUNCT_COMPRESS_MAX = 0.43f;
    /** 引号的固定占位比例（Word 实测 4.27/12 ≈ 0.356 em）。 */
    private static final float QUOTE_FIXED_RATIO = 0.356f;
    /** 中西文之间的自动间距。 */
    private static final float AUTO_SPACE_RATIO = 0.25f;

    /** 单个字符的排版信息。 */
    private static final class Glyph {
        char c;
        float x;            // 相对行首的横坐标
        float width;        // 字符框宽度（已压缩）
        float fontSize;
        Typeface typeface;
        int color = 0xFF000000;
        boolean bold, italic, underline, strike;
        boolean quoteFixed;
        int vertAlign;      // 0 普通 1 上标 2 下标
    }

    private static final class Row {
        final List<Glyph> glyphs = new ArrayList<>();
        float width;
    }

    private final List<Row> rows = new ArrayList<>();
    private float baseSize;
    private boolean justify;
    private float lineHeight;
    /** 0 左 1 中 2 右 3 两端。 */
    private int align;
    /** 行宽（居中/右对齐需要按可用宽度计算偏移）。 */
    private float lineWidth;

    static boolean isHan(char c) {
        return (c >= '\u4e00' && c <= '\u9fff') || c == '\u3000';
    }

    static boolean isPunct(char c) {
        return PUNCT_END.indexOf(c) >= 0 || PUNCT_CLOSE.indexOf(c) >= 0
                || PUNCT_OPEN.indexOf(c) >= 0 || QUOTE_CHARS.indexOf(c) >= 0;
    }

    /** 该字符最多能压掉多少（pt）。引号 2/3 em，其余标点 1/3 em。 */
    private static float compressLimit(char c, float size) {
        if (QUOTE_CHARS.indexOf(c) >= 0) return size * (1f - QUOTE_FIXED_RATIO);
        if (isPunct(c)) return size * PUNCT_COMPRESS_MAX;
        return 0f;
    }

    /** 分配压缩时的单处上限（与 compressLimit 一致）。 */
    private static float compressAllocCap(char c, float size) {
        return compressLimit(c, size);
    }

    static boolean isLatin(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isEndPunct(char c) {
        return PUNCT_END.indexOf(c) >= 0 || PUNCT_CLOSE.indexOf(c) >= 0
                || c == '”' || c == '’';
    }

    /** 起始类标点（含前引号）：不得出现在行尾。 */
    private static boolean isOpenPunct(char c) {
        return PUNCT_OPEN.indexOf(c) >= 0 || c == '“' || c == '‘';
    }

    /**
     * 排版。
     *
     * @param text        带 span 的文本（字号/字体/颜色/粗细来自 span）
     * @param width       可用行宽（不含首行缩进）
     * @param firstIndent 首行额外缩进
     * @param baseSize    段落基准字号
     * @param justify     是否两端对齐
     * @param lineHeight  行高（用于绘制时垂直居中字形）
     */
    WordTextLayout(CharSequence text, float width, float firstIndent,
                   float baseSize, boolean justify, float lineHeight) {
        this(text, width, firstIndent, baseSize, justify, lineHeight, justify ? 3 : 0);
    }

    /**
     * @param align 0 左对齐 1 居中 2 右对齐 3 两端对齐（Word 的 jc）
     */
    WordTextLayout(CharSequence text, float width, float firstIndent,
                   float baseSize, boolean justify, float lineHeight, int align) {
        this.baseSize = baseSize;
        this.justify = justify;
        this.lineHeight = lineHeight;
        this.align = align;
        layout(text, width, firstIndent);
    }

    int lineCount() {
        return Math.max(1, rows.size());
    }

    /* ---------------- 度量与断行 ---------------- */

    private void layout(CharSequence text, float width, float firstIndent) {
        int n = text.length();
        if (n == 0) {
            Row r = new Row();
            Glyph g = new Glyph();
            g.c = ' ';
            g.width = baseSize * 0.5f;
            g.fontSize = baseSize;
            r.glyphs.add(g);
            rows.add(r);
            return;
        }
        TextPaint paint = new TextPaint();
        paint.setAntiAlias(true);
        Glyph[] glyphs = new Glyph[n];
        paint.setTextSize(baseSize);
        for (int i = 0; i < n; i++) {
            Glyph g = new Glyph();
            g.c = text.charAt(i);
            g.fontSize = baseSize;
            if (text instanceof Spanned) {
                Spanned sp = (Spanned) text;
                AbsoluteSizeSpan[] sz = sp.getSpans(i, i + 1, AbsoluteSizeSpan.class);
                if (sz.length > 0) g.fontSize = sz[0].getSize();
                DocxDoc.FontFamilySpan[] ff = sp.getSpans(i, i + 1, DocxDoc.FontFamilySpan.class);
                if (ff.length > 0) g.typeface = ff[0].typeface;
                StyleSpan[] st = sp.getSpans(i, i + 1, StyleSpan.class);
                for (StyleSpan s : st) {
                    if ((s.getStyle() & Typeface.BOLD) != 0) g.bold = true;
                    if ((s.getStyle() & Typeface.ITALIC) != 0) g.italic = true;
                }
                ForegroundColorSpan[] fc = sp.getSpans(i, i + 1, ForegroundColorSpan.class);
                if (fc.length > 0) g.color = fc[0].getForegroundColor();
                g.underline = sp.getSpans(i, i + 1, UnderlineSpan.class).length > 0;
                g.strike = sp.getSpans(i, i + 1, StrikethroughSpan.class).length > 0;
                if (sp.getSpans(i, i + 1, SuperscriptSpan.class).length > 0) g.vertAlign = 1;
                if (sp.getSpans(i, i + 1, SubscriptSpan.class).length > 0) g.vertAlign = 2;
            }
            paint.setTextSize(g.fontSize);
            paint.setTypeface(g.typeface);
            if (QUOTE_CHARS.indexOf(g.c) >= 0) {
                // 引号按 1 em 占位参与装填，但可压到 0.356 em（实测 12pt → 4.27pt）。
                // 也就是说引号是“最优先被压缩”的标点：可压量 0.644 em，
                // 远大于句读标点的 0.43 em。若一开始就按窄宽算，会多排字。
                g.quoteFixed = true;
                // 引号按 1 em 占位参与断行判断；实际渲染宽度由压缩矩阵决定。
                g.width = g.fontSize;
            } else if (isPunct(g.c) || isHan(g.c)) {
                // 全角标点与汉字都是 1 em 方格。汉字不要用 paint 量：
                // measureText 会按像素取整，10.5pt/14pt 下每字少算约 0.06pt，
                // 一行 30 个字就差出 2pt，足以多塞进一个字、把断行带偏。
                g.width = g.fontSize;
            } else {
                g.width = paint.measureText(String.valueOf(g.c));
            }
            glyphs[i] = g;
        }

        // 行内装填 + 弹性压缩
        int i = 0;
        float indent = firstIndent;
        while (i < n) {
            float avail = width - indent;
            float rowIndent = Math.max(0f, indent);
            this.lineWidth = width;
            Row row = new Row();
            float used = 0f;
            List<Integer> punctIdx = new ArrayList<>();
            int start = i;
            while (i < n) {
                Glyph g = glyphs[i];
                float space = spaceBefore(glyphs, i);
                float need = space + g.width;
                boolean fits = used + need <= avail + 0.05f;
                if (!fits) {
                    // 实测 Word 的规则很简洁：贪心装填，超出后把缺口平摊给行内
                    // 可压缩标点（引号固定为 0.356 em 已计入宽度，这里只算句读标点）。
                    // 缺口能被行内标点吸收就收下这个字；否则断行。
                    float over = used + need - avail;
                    if (over <= trimCapacity(glyphs, start, i, n) + 0.05f) {
                        fits = true;
                    } else if (isEndPunct(g.c)) {
                        fits = true;      // 行末标点悬挂到边界外
                    }
                }
                if (!fits) break;
                g.x = used + space;
                used += need;
                if (isPunct(g.c) && compressLimit(g.c, g.fontSize) > 0f) punctIdx.add(i);
                i++;
            }
            if (i == start) i = start + 1;      // 兜底
            // 避头尾
            while (i < n && i > start + 1) {
                char head = glyphs[i].c;
                char tail = glyphs[i - 1].c;
                if (isEndPunct(head) || isOpenPunct(tail)) i--;
                else break;
            }
            // 本行要放 [start, i)。先按 Word 的方式分配标点压缩：
            // 压缩量 = 自然宽度 − 可用宽度，平均摊到行内每个标点
            // （实测 Word 5pt 分摊到 3 个标点 → 每处 1.67pt，不是压满可用余量）。
            float natural = 0f;
            for (int k = start; k < i; k++) {
                natural += (k == start ? 0f : spaceBefore(glyphs, k)) + glyphs[k].width;
            }
            float over = natural - avail;
            if (over > 0.01f && !punctIdx.isEmpty()) {
                // 缺口平摊到行内句读标点；每处不超过 1/3 em。
                // 实测 Word 5pt 分给 3 个标点 → 每处 1.67pt，正是“均分后截断”。
                // 先让引号压满，再让句读标点补零头；仍不足才均分剩余
                float remain = over;
                float punctBudget = baseSize * 0.43f;
                for (int pass = 0; pass < 2 && remain > 0.01f; pass++) {
                    int cnt = 0;
                    for (int idx : punctIdx) {
                        if (idx >= i) continue;
                        boolean isQ = QUOTE_CHARS.indexOf(glyphs[idx].c) >= 0;
                        if ((pass == 0) != isQ) continue;
                        cnt++;
                    }
                    if (cnt == 0) continue;
                    float each = remain / cnt;
                    for (int idx : punctIdx) {
                        if (idx >= i) continue;
                        boolean isQ = QUOTE_CHARS.indexOf(glyphs[idx].c) >= 0;
                        if ((pass == 0) != isQ) continue;
                        float cap = compressAllocCap(glyphs[idx].c, glyphs[idx].fontSize);
                        float take = Math.min(each, cap);
                        if (!isQ) take = Math.min(take, punctBudget);
                        if (take <= 0f) continue;
                        glyphs[idx].width -= take;
                        glyphs[idx].quoteFixed = false;   // 已按实际宽度算过
                        remain -= take;
                        if (!isQ) punctBudget -= take;
                    }
                }
            }
            // 排定横坐标（此时宽度已定，两端对齐也在这一步完成）
            float x = rowIndent;
            float contentEnd = 0f;
            for (int k = start; k < i; k++) {
                Glyph g = glyphs[k];
                float space = k == start ? 0f : spaceBefore(glyphs, k);
                g.x = x + space;
                x += space + g.width;
                if (k == i - 1) contentEnd = g.x + g.width;
            }
            row.width = x;
            // 两端对齐：把剩余空间平均加到字与字之间（Word 的 jc=both）。
            // 只对齐“排满”的行；末行与短行保持左对齐。
            if (justify && i < n && (i - start) > 1) {
                float room = avail - contentEnd;
                if (room > 0.5f) {
                    float add = room / (i - start);
                    float x2 = rowIndent;
                    for (int k = start; k < i; k++) {
                        Glyph g = glyphs[k];
                        float space = k == start ? 0f : spaceBefore(glyphs, k) + add;
                        g.x = x2 + space;
                        x2 += space + g.width;
                        row.glyphs.add(g);
                    }
                    row.width = x2 - rowIndent;
                    applyRowAlign(row, avail + rowIndent, rowIndent);
                    rows.add(row);
                    indent = 0f;
                    continue;
                }
            }
            for (int k = start; k < i; k++) row.glyphs.add(glyphs[k]);
            // 居中 / 右对齐：整行按可用宽度平移
            applyRowAlign(row, avail + rowIndent, rowIndent);
            rows.add(row);
            indent = 0f;
        }
    }

    /**
     * 行内句读标点还能吸收多少缺口（pt）。
     * 实测 Word 每处句读标点最多压 1/3 em，一处即可吸收整行 4~5pt 的缺口。
     */
    private static float trimCapacity(Glyph[] glyphs, int start, int end, int n) {
        float quote = 0f;
        float punct = 0f;
        float em = 0f;
        for (int k = start; k < end; k++) {
            char c = glyphs[k].c;
            float size = glyphs[k].fontSize;
            em = Math.max(em, size);
            if (QUOTE_CHARS.indexOf(c) >= 0) {
                quote += size * (1f - QUOTE_FIXED_RATIO);
            } else if (isPunct(c)) {
                punct += size * PUNCT_COMPRESS_MAX;
            }
        }
        // 引号优先压满；句读标点合计约一个字宽的额度。
        // 这个上限是逐行实测校准出来的：给到每处 1/3 em 的满额，
        // 含 4~5 个标点的行会被误判为可排（notice.docx 曾多排 2 字）。
        float punctCap = Math.min(punct, em * 0.43f);
        return quote + punctCap;
    }

    /** 紧邻的下一字符是否是句读标点（用于「标点收尾」判断，只允许借用 1 个位置）。 */
    private static boolean hasEndPunctAfter(Glyph[] glyphs, int from, int n) {
        return from + 1 < n && isEndPunct(glyphs[from + 1].c);
    }

    /**
     * 居中（1）/ 右对齐（2）。
     *
     * <p>row.glyphs 的 x 已从行起始位置（含首行缩进）算起，所以这里只在
     * 「行起点 → 行右边界」这段内做偏移，不能把缩进重复叠加进来，
     * 否则居中段落会整体右移一个缩进量（列表样本实测偏 16pt）。
     */
    private void applyRowAlign(Row row, float available, float rowStart) {
        if (align != 1 && align != 2) return;
        if (row.glyphs.isEmpty()) return;
        float usable = available - rowStart;      // 去掉缩进后的可用宽度
        float shift = align == 1
                ? (usable - row.width) / 2f
                : (usable - row.width);
        if (shift <= 0.01f) return;
        for (Glyph g : row.glyphs) g.x += shift;
        row.width += shift;
    }

    private float spaceBefore(Glyph[] glyphs, int i) {
        if (i <= 0) return 0f;
        char p = glyphs[i - 1].c;
        char c = glyphs[i].c;
        // 自动间距只在「汉字 ↔ 数字/拉丁」之间加。引号、标点都不参与，
        // 否则 “全覆盖” 会变成 “ 全覆盖（多出半格）。
        if (isPunct(p) || isPunct(c)) return 0f;
        if ((isHan(p) && isLatin(c)) || (isLatin(p) && isHan(c))) {
            return glyphs[i].fontSize * AUTO_SPACE_RATIO;
        }
        return 0f;
    }

    /* ---------------- 绘制 ---------------- */

    void draw(Canvas canvas) {
        drawRange(canvas, 0, rows.size(), 0f);
    }

    /**
     * 只绘制 [from, to) 这几行，并整体上移 topOffset。
     * 段落跨页时靠它把同一段的不同行画到不同页上。
     */
    void drawRange(Canvas canvas, int from, int to, float topOffset) {
        TextPaint paint = new TextPaint();
        paint.setAntiAlias(true);
        for (int r = Math.max(0, from); r < Math.min(to, rows.size()); r++) {
            Row row = rows.get(r);
            float rowTop = r * lineHeight - topOffset;
            for (Glyph g : row.glyphs) {
                paint.setTextSize(g.fontSize);
                paint.setTypeface(g.typeface);
                paint.setColor(g.color);
                paint.setFakeBoldText(g.bold);
                paint.setTextSkewX(g.italic ? -0.25f : 0f);
                paint.setUnderlineText(g.underline);
                paint.setStrikeThruText(g.strike);
                float baseline = rowTop + (lineHeight + g.fontSize * 0.72f) / 2f;
                if (g.vertAlign == 1) baseline -= g.fontSize * 0.35f;
                if (g.vertAlign == 2) baseline += g.fontSize * 0.2f;
                canvas.drawText(String.valueOf(g.c), g.x, baseline, paint);
            }
        }
        paint.setFakeBoldText(false);
        paint.setTextSkewX(0f);
        paint.setUnderlineText(false);
        paint.setStrikeThruText(false);
    }
}
