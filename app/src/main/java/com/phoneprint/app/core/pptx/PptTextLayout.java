package com.phoneprint.app.core.pptx;

import android.graphics.Canvas;
import android.graphics.Typeface;
import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/**
 * PowerPoint 文本行的排版与绘制。
 *
 * <p>与 Word 不同，PowerPoint 的断行规则很简单（实测 PowerPoint 导出的 PDF）：
 * <ul>
 *   <li>每个字符按自身步进宽度装填，全角标点也按 1 em 占位，<b>不做弹性压缩</b>；</li>
 *   <li>没有避头尾：逗号可以出现在行首（Word 会把它拉回上一行）；</li>
 *   <li>汉字与西文之间不额外加间距（Word 会加 1/4 em）；</li>
 *   <li>单倍行距恒为 1.2 × 字号，与字体无关。</li>
 * </ul>
 * 所以这里只需要「按测量宽度贪心装填 + 可选两端对齐」。
 *
 * <p>坐标单位是 pt，与 PrintDoc 的绘制坐标系一致。
 */
final class PptTextLayout {

    /** 一行里的一个字符（已带上具体的绘制样式）。 */
    static final class Glyph {
        char c;
        float x;
        float width;
        float fontSize;
        Typeface typeface;
        int color = 0xFF000000;
        boolean bold, italic, underline, strike;
        int vertAlign;      // 0 普通 1 上标 2 下标
        /** 该字符前的额外间距（字符间距 / 两端对齐拆分用）。 */
        float spaceBefore;
    }

    static final class Row {
        final List<Glyph> glyphs = new ArrayList<>();
        /** 本行从左到右的排布宽度。 */
        float width;
        /** 本行起点相对段落左边界（缩进后）的偏移。 */
        float offsetX;
    }

    private final List<Row> rows = new ArrayList<>();
    private final float lineHeight;
    private final int align;        // 0 左 1 中 2 右 3 两端
    private final float boxWidth;

    /**
     * @param glyphs      按顺序准备好的字符
     * @param boxWidth    文本框内可用的行宽（已扣掉左右内边距）
     * @param lineHeight  行高（pt）
     * @param align       0 左 1 中 2 右 3 两端
     * @param firstIndent 首行相对段落左边界额外的左移量（悬挂缩进为 0，缩进为正值）
     */
    PptTextLayout(List<Glyph> glyphs, float boxWidth, float lineHeight, int align,
                  float firstIndent) {
        this.boxWidth = Math.max(1f, boxWidth);
        this.lineHeight = Math.max(1f, lineHeight);
        this.align = align;
        layout(glyphs, firstIndent);
    }

    int lineCount() {
        return Math.max(1, rows.size());
    }

    float lineHeight() {
        return lineHeight;
    }

    /** 段落总高度：行数 × 行高。PowerPoint 对最后一行也计满行高。 */
    float height() {
        return lineCount() * lineHeight;
    }

    List<Row> rows() {
        return rows;
    }

    private void layout(List<Glyph> glyphs, float firstIndent) {
        int n = glyphs == null ? 0 : glyphs.size();
        if (n == 0) {
            rows.add(new Row());
            return;
        }
        int i = 0;
        boolean first = true;
        while (i < n) {
            float start = first ? Math.max(0f, firstIndent) : 0f;
            float avail = Math.max(1f, boxWidth - start);

            Row row = new Row();
            row.offsetX = start;
            float used = 0f;
            int begin = i;
            while (i < n) {
                Glyph g = glyphs.get(i);
                float need = g.spaceBefore + g.width;
                if (used + need > avail + 0.02f) {
                    // 行首字符就超宽时也要放一个，否则会空转成死循环
                    if (i == begin) {
                        g.x = used;
                        used += need;
                        row.glyphs.add(g);
                        i++;
                    }
                    break;
                }
                g.x = used;
                used += need;
                row.glyphs.add(g);
                i++;
            }
            row.width = used;

            if (align == 1 || align == 2) {
                float room = avail - used;
                if (room > 0.02f) {
                    float shift = align == 1 ? room / 2f : room;
                    for (Glyph g : row.glyphs) g.x += shift;
                    row.width = used + shift;
                }
            } else if (align == 3 && i < n && row.glyphs.size() > 1) {
                // 两端对齐：末行（i >= n）不拉伸，与 PowerPoint 一致
                float room = avail - used;
                if (room > 0.02f) {
                    float add = room / row.glyphs.size();
                    float x = 0f;
                    for (Glyph g : row.glyphs) {
                        g.x = x;
                        x += g.spaceBefore + g.width + add;
                    }
                    row.width = used + room;
                }
            }
            rows.add(row);
            first = false;
        }
    }

    /** 把整段画到 canvas 的 (x, y) 处（y 为段落顶边）。 */
    void draw(Canvas canvas, float x, float y) {
        drawRange(canvas, x, y, 0, rows.size());
    }

    /** 只画 [from, to) 这几行；y 为「第一行顶边」对应的画布坐标。 */
    void drawRange(Canvas canvas, float x, float y, int from, int to) {
        TextPaint paint = new TextPaint();
        paint.setAntiAlias(true);
        StringBuilder run = new StringBuilder();
        for (int r = Math.max(0, from); r < Math.min(to, rows.size()); r++) {
            Row row = rows.get(r);
            float rowTop = y + r * lineHeight;
            // 同一行里「样式相同且位置连续」的字符合并成一段再 drawText。
            // 逐字 drawText 会让 PdfDocument 为每个字符建一个字体子集：
            // 既让 PDF 体积暴涨（实测 6.6MB vs 0.27MB），又会让字体编码错乱成乱码。
            int i = 0;
            while (i < row.glyphs.size()) {
                Glyph first = row.glyphs.get(i);
                applyStyle(paint, first);
                float baseline = rowTop + baselineOffset(paint);
                float startX = x + row.offsetX + first.x;
                run.setLength(0);
                run.append(first.c);
                float prevEnd = first.x + first.width;
                int j = i + 1;
                while (j < row.glyphs.size()) {
                    Glyph g = row.glyphs.get(j);
                    if (!sameStyle(first, g)) break;
                    // 位置必须首尾相接（中间没有对齐拉伸或字距变化）。
                    // 容差 2pt：逐字宽度是按「整串差分」算的，与整串实际渲染
                    // 还会有极小的舍入差；卡太死会让每行都退化成逐字绘制，
                    // 既拖慢排版，又让 PDF 文本层被拆成一个个单字。
                    if (Math.abs(g.x - prevEnd) > 2f) break;
                    run.append(g.c);
                    prevEnd = g.x + g.width;
                    j++;
                }
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setShader(null);
                canvas.drawText(run.toString(), startX, baseline, paint);
                i = j;
            }
        }
        paint.setFakeBoldText(false);
        paint.setTextSkewX(0f);
        paint.setUnderlineText(false);
        paint.setStrikeThruText(false);
    }

    private static boolean sameStyle(Glyph a, Glyph b) {
        return a.fontSize == b.fontSize
                && a.color == b.color
                && a.bold == b.bold
                && a.italic == b.italic
                && a.underline == b.underline
                && a.strike == b.strike
                && a.vertAlign == b.vertAlign
                && a.typeface == b.typeface;
    }

    private static void applyStyle(TextPaint paint, Glyph g) {
        // 字号取整：Android 的 PdfDocument 遇到非整数字号会退化成 Type3 位图字体，
        // 表现为整行中文渲染成乱码（实测 11.4pt / 12.28pt 必乱、19.3pt 正常）。
        // 打印视觉上 0.5pt 的差异不可见，但取整能让 PDF 走正常的 Identity-H 文本路径。
        paint.setTextSize(Math.round(g.fontSize));
        paint.setTypeface(g.typeface);
        paint.setColor(g.color);
        paint.setFakeBoldText(g.bold);
        paint.setTextSkewX(g.italic ? -0.25f : 0f);
        paint.setUnderlineText(g.underline);
        paint.setStrikeThruText(g.strike);
    }

    float baselineOffset(TextPaint paint) {
        return lineHeight - paint.getFontMetrics().descent;
    }

    /**
     * 按字体取基线偏移（相对「行框顶边」）。
     *
     * <p>实测方法：12 个字号 × 3 种字体，固定框高 29.08pt、anchor=top、单行，
     * 从 PowerPoint 导出的 PDF 里读基线，与 XML 的 <code>a:off/@y</code> 相减。
     *
     * <p>结论（误差 &lt; 0.55pt，见下表）：
     * <pre>
     *   baseline − 框顶 = 上内边距 + 行高 − descent×字号
     *                   = 3.6 + 1.2×字号 − descent×字号
     * </pre>
     * 即：字形在行框内「贴顶」，行高 1.2em 多出的空间全部落在基线以下的 descender 区。
     * 三组字体实测残差：雅黑 +0.2~+0.4、宋体 −0.3、等线 −0.3~−0.5，均在 0.5pt 内。
     *
     * <p>这条规律与「字形垂直居中」的直觉不同：居中模型在宋体上会偏 −2.4pt、
     * 在雅黑上偏 −3.1pt（宋体 descender 只有 0.14em，居中会把基线压下去）。
     * 上内边距由调用方加上，这里只返回「行高 − descent×字号」这部分。
     */
    static float baselineOffset(Typeface typeface, float textSize, float lineHeight) {
        TextPaint paint = new TextPaint();
        paint.setTypeface(typeface);
        paint.setTextSize(textSize);
        android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
        // descent 为正，直接减去即可
        return lineHeight - fm.descent;
    }
}
