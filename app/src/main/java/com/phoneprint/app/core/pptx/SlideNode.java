package com.phoneprint.app.core.pptx;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;

/**
 * 一个绘制节点：形状（含文本）、图片、表格、组合。
 *
 * <p>为什么不用 Canvas 的 saveLayer 做组合：打印是 240dpi 的光栅化，
 * saveLayer 会额外分配整页大小的离屏位图，几十个组合就能把内存打爆。
 * 这里把组合的变换直接下发到每个子节点的 Canvas 上（平移 + 缩放 + 旋转），
 * 子节点自带的旋转再叠加一层，效果等价于 PowerPoint 的组变换。
 */
final class SlideNode {

    /* ---------------- 节点类型 ---------------- */

    static final int SHAPE = 0;
    static final int PICTURE = 1;
    static final int TABLE = 2;
    static final int GROUP = 3;

    int kind = SHAPE;

    /** 预设几何名，如 rect / roundRect / ellipse / triangle / line … */
    String prst = "rect";
    /** 自定义几何（custGeom）的路径，坐标已归一化到 0..1。 */
    Path customPath;
    /** 预设几何的参数（adj1、adj2…），avLst 里给出。 */
    final List<Float> adjust = new ArrayList<>();

    /** 形状框（pt，已含组合变换）。 */
    RectF frame = new RectF();
    /** 旋转角（度，顺时针为正）。 */
    float rotation;
    boolean flipH, flipV;

    /* 填充与线条 */
    int fillColor = -1;             // -1 表示无填充
    float fillAlpha = 1f;
    /** 渐变：从 startColor 到 endColor，角度按 OOXML 的 ang（60000 分之一度）。 */
    int gradStart = -1, gradEnd = -1;
    float gradAngle;
    int lineColor = -1;
    float lineWidth = 1f;
    int lineDash;                   // 0 实线 1 虚线 2 点线
    float lineAlpha = 1f;

    /* 图片 */
    android.graphics.Bitmap bitmap;
    /** 图片裁剪（blipFill 的 srcRect），0..1 比例。 */
    float cropL, cropT, cropR, cropB;

    /* 文本 */
    final List<TextBlock> texts = new ArrayList<>();
    /**
     * 文本框内边距（pt）。
     *
     * <p>不是同一个默认值：实测 PowerPoint 导出的 PDF，
     * <ul>
     *   <li>文本框（txBox="1"）：lIns = 7.2（0.1in）——标题 x=56 → 文字 x=63.22</li>
     *   <li>自动形状（prstGeom）：lIns = 12.6（0.175in）——卡片 x=56 → 文字 x=68.57</li>
     * </ul>
     * 两者差 5.4pt，混用会让形状里的文字整体偏左半个字。默认值按文本框给，
     * 解析时若发现是自动形状再改成 12.6。
     */
    float insL = 7.2f, insT = 3.6f, insR = 7.2f, insB = 3.6f;
    /** 垂直锚点：0 上 1 中 2 下。<b>默认是「上」</b>——bodyPr 不写 anchor 时 PowerPoint 按顶对齐。 */
    int anchor = 0;
    /** 是否自动换行。 */
    boolean wrap = true;

    /* 表格 */
    TableModel table;

    /* 组合 */
    final List<SlideNode> children = new ArrayList<>();

    /* ---------------- 文本模型 ---------------- */

    /** 段落。 */
    static final class TextBlock {
        final List<Span> spans = new ArrayList<>();
        int align = 0;              // 0 左 1 中 2 右 3 两端
        float indent;               // 左缩进（pt）
        float hanging;              // 悬挂缩进（正数，pt）
        int level;                  // 大纲级别 0..8
        float spaceBefore;          // pt
        float spaceAfter;           // pt
        /** 行距倍数（默认 1.0 = 单倍 = 1.2em）。 */
        float lineMult = 1f;
        /** >0 时是固定行高（pt），优先于 lineMult。 */
        float lineExact;
        /** 项目符号字符；null 表示无。 */
        String bulletChar;
        String bulletFont;
        int bulletColor = -1;
        /** 自动编号（buAutoNum）的类型，如 arabicPeriod。 */
        String autoNum;
        int autoNumStart = 1;
        boolean bulletFromLayout;   // 来自版式/母版，颜色字体要跟随文本

        /** 段落默认字体与字号（endParaRPr / defRPr）。 */
        float defSize = 18f;
        String defFont;
        int defColor = 0xFF000000;
        boolean defBold;
    }

    /** 一个 run（同一样式的一段文字）。 */
    static final class Span {
        String text = "";
        float size = 18f;
        String font;
        /** 已解析出的字体（解析阶段就查好，绘制时不再查表）。 */
        android.graphics.Typeface typeface;
        int color = 0xFF000000;
        boolean bold, italic, underline, strike;
        int vertAlign;              // 0 普通 1 上标 2 下标
        float spacing;              // 字符间距（pt）
    }

    /* ---------------- 表格模型 ---------------- */

    static final class TableModel {
        final List<Float> cols = new ArrayList<>();
        final List<TableRow> rows = new ArrayList<>();
        int lineColor = 0xFF808080;
        float lineWidth = 0.75f;
    }

    static final class TableRow {
        final List<TableCell> cells = new ArrayList<>();
        float height = 18f;
    }

    static final class TableCell {
        final List<TextBlock> texts = new ArrayList<>();
        int fill = -1;
        /** 单元格内边距。DrawingML 默认 marL/R=0.1in、marT/B=0.05in。 */
        float insL = 7.2f, insT = 3.6f, insR = 7.2f, insB = 3.6f;
        /** 垂直锚点：0 上 1 中 2 下。<b>表格单元格默认是「上」</b>（与形状不同）。 */
        int anchor = 0;
        int spanH = 1, spanV = 1;
        boolean merged;             // 被合并掉的占位（不绘制）
        int borderTop = -1, borderBottom = -1, borderLeft = -1, borderRight = -1;
        float borderWidth = 0.75f;
    }

    /* ---------------- 绘制 ---------------- */

    void draw(Canvas canvas, Paint paint) {
        switch (kind) {
            case GROUP:
                drawGroup(canvas, paint);
                return;
            case TABLE:
                drawTable(canvas, paint);
                return;
            default:
                drawLeaf(canvas, paint);
        }
    }

    private void drawGroup(Canvas canvas, Paint paint) {
        int save = canvas.save();
        applyFrameTransform(canvas);
        for (SlideNode child : children) child.draw(canvas, paint);
        canvas.restoreToCount(save);
    }

    /** 把本节点的旋转/翻转应用到画布，平移量交给各自的绝对坐标。 */
    private void applyFrameTransform(Canvas canvas) {
        if (rotation != 0f) {
            canvas.rotate(rotation, frame.centerX(), frame.centerY());
        }
        if (flipH || flipV) {
            canvas.scale(flipH ? -1f : 1f, flipV ? -1f : 1f,
                    frame.centerX(), frame.centerY());
        }
    }

    private void drawLeaf(Canvas canvas, Paint paint) {
        int save = canvas.save();
        applyFrameTransform(canvas);

        Path path = buildPath();
        if (kind == PICTURE) {
            drawPicture(canvas, paint);
        } else {
            if (fillColor != -1 || gradStart != -1) {
                if (gradStart != -1) {
                    paint.setShader(gradient());
                } else {
                    paint.setShader(null);
                    paint.setColor(fillColor);
                    paint.setAlpha(Math.round(255 * fillAlpha));
                }
                paint.setStyle(Paint.Style.FILL);
                canvas.drawPath(path, paint);
                paint.setShader(null);
            }
            if (lineColor != -1 && lineWidth > 0f) {
                strokeShape(canvas, paint, path);
            }
        }
        if (prst.startsWith("line") || "straightConnector1".equals(prst)
                || "bentConnector3".equals(prst)) {
            // 连线只有线，没有填充；位置由 xfrm 的 flipH/flipV 决定方向
            drawConnector(canvas, paint);
        }
        if (!texts.isEmpty()) {
            drawTexts(canvas, paint);
        }
        canvas.restoreToCount(save);
    }

    private void strokeShape(Canvas canvas, Paint paint, Path path) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setColor(lineColor);
        paint.setAlpha(Math.round(255 * lineAlpha));
        paint.setStrokeWidth(Math.max(0.2f, lineWidth));
        paint.setStrokeJoin(Paint.Join.MITER);
        paint.setStrokeCap(Paint.Cap.BUTT);
        applyDash(paint, lineDash, lineWidth);
        canvas.drawPath(path, paint);
        paint.setPathEffect(null);
    }

    static void applyDash(Paint paint, int dash, float width) {
        float w = Math.max(0.4f, width);
        switch (dash) {
            case 1:
                paint.setPathEffect(new DashPathEffect(new float[]{w * 3f, w * 2f}, 0));
                break;
            case 2:
                paint.setPathEffect(new DashPathEffect(new float[]{w, w * 1.6f}, 0));
                break;
            default:
                paint.setPathEffect(null);
        }
    }

    private android.graphics.Shader gradient() {
        // OOXML 的角度以 60000 分之一度计，0° 表示从左到右
        double rad = Math.toRadians(gradAngle / 60000.0);
        float cx = frame.centerX(), cy = frame.centerY();
        float half = Math.max(frame.width(), frame.height()) / 2f;
        float dx = (float) (Math.cos(rad) * half);
        float dy = (float) (Math.sin(rad) * half);
        return new android.graphics.LinearGradient(
                cx - dx, cy - dy, cx + dx, cy + dy,
                gradStart, gradEnd, android.graphics.Shader.TileMode.CLAMP);
    }

    private void drawConnector(Canvas canvas, Paint paint) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setColor(lineColor == -1 ? 0xFF000000 : lineColor);
        paint.setAlpha(Math.round(255 * lineAlpha));
        paint.setStrokeWidth(Math.max(0.3f, lineWidth));
        applyDash(paint, lineDash, lineWidth);
        canvas.drawLine(frame.left, frame.top, frame.right, frame.bottom, paint);
        paint.setPathEffect(null);
    }

    private void drawPicture(Canvas canvas, Paint paint) {
        if (bitmap == null) return;
        RectF dst = new RectF(frame);
        android.graphics.Rect src = srcRectOf();
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setFilterBitmap(true);
        paint.setAntiAlias(true);
        if (src != null) {
            canvas.drawBitmap(bitmap, src, dst, paint);
        } else {
            canvas.drawBitmap(bitmap, null, dst, paint);
        }
        paint.setFilterBitmap(false);
    }

    private android.graphics.Rect srcRectOf() {
        if (cropL <= 0f && cropT <= 0f && cropR <= 0f && cropB <= 0f) return null;
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int l = Math.round(w * cropL);
        int t = Math.round(h * cropT);
        int r = Math.round(w * (1f - cropR));
        int b = Math.round(h * (1f - cropB));
        if (r - l < 1 || b - t < 1) return null;
        return new android.graphics.Rect(l, t, r, b);
    }

    /* ---------------- 文本绘制 ---------------- */

    private void drawTexts(Canvas canvas, Paint paint) {
        float x = frame.left + insL;
        float w = Math.max(1f, frame.width() - insL - insR);
        float h = frame.height() - insT - insB;

        List<PptTextLayout> layouts = new ArrayList<>();
        float total = 0f;
        for (TextBlock tb : texts) {
            PptTextLayout l = buildLayout(tb, w);
            layouts.add(l);
            total += tb.spaceBefore + l.height() + tb.spaceAfter;
        }
        float y;
        if (anchor == 1) y = frame.top + insT + Math.max(0f, (h - total) / 2f);
        else if (anchor == 2) y = frame.top + insT + Math.max(0f, h - total);
        else y = frame.top + insT;

        for (int i = 0; i < layouts.size(); i++) {
            TextBlock tb = texts.get(i);
            y += tb.spaceBefore;
            PptTextLayout l = layouts.get(i);
            // 正文从 marL 开始（相对文本框内沿）
            float px = x + tb.indent;
            drawBullet(canvas, paint, tb, x, y, w, l, i);
            l.draw(canvas, px, y);
            y += l.height() + tb.spaceAfter;
        }
    }

    /**
     * 项目符号：画在悬挂区里，即 marL − hanging 处（hanging 通常等于 marL，
     * 于是符号正好落在文本框内沿）。
     * 实测 mixed 样本：文本框 x=56、lIns=7.2、marL=22.86，正文 x=85.78，
     * 项目符号 x=63.22 ≈ 56+7.2+0，即 marL − hanging。
     */
    private void drawBullet(Canvas canvas, Paint paint, TextBlock tb, float x, float y,
                            float w, PptTextLayout layout, int index) {
        String text = tb.autoNum != null
                ? autoNumLabel(tb.autoNum, tb.autoNumStart + index)
                : tb.bulletChar;
        if (text == null || text.isEmpty()) return;
        if (layout.rows().isEmpty()) return;

        PptTextLayout.Glyph probe = firstGlyph(layout);
        float size = probe != null ? probe.fontSize : tb.defSize;
        android.graphics.Typeface tf = probe != null && probe.typeface != null
                ? probe.typeface : null;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setAlpha(255);
        paint.setTypeface(tf);
        paint.setTextSize(size);
        paint.setTextSkewX(0f);
        paint.setFakeBoldText(false);
        paint.setUnderlineText(false);
        paint.setStrikeThruText(false);
        // 颜色：显式指定优先，否则跟随本段第一个字
        int color = tb.bulletColor != -1 ? tb.bulletColor
                : (probe != null ? probe.color : tb.defColor);
        paint.setColor(color);

        // 符号左端 = marL − hanging（hanging 一般等于 marL，于是正好落在内沿）
        float bulletLeft = x + Math.max(0f, tb.indent - tb.hanging);
        float rowHeight = layout.lineHeight();
        float baseline = y + PptTextLayout.baselineOffset(tf, size, rowHeight);
        drawBulletGlyph(canvas, paint, text, bulletLeft, baseline, size);
    }

    /**
     * 画项目符号。
     *
     * <p>• 和 · 这类符号在很多中文字体里没有字形，Android 会退化成 Type3 位图字体；
     * 一个 PDF 里混进 Type3 之后，同一页的中文会整段渲染成乱码、体积也翻倍
     * （实测 mixed.pptx：6.6MB 且中文全乱）。所以圆点类符号直接用矢量圆画，
     * 数字/字母类编号才走 drawText。
     */
    private static void drawBulletGlyph(Canvas canvas, Paint paint, String text,
                                        float left, float baseline, float size) {
        char c = text.isEmpty() ? '·' : text.charAt(0);
        boolean dot = (c == '\u2022' || c == '\u00B7' || c == '\u2219' || c == '\u25CF');
        if (dot) {
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setPathEffect(null);
            paint.setShader(null);
            float r = Math.max(0.8f, size * 0.16f);
            // 圆点垂直居中在「正文行高的一半」处，与 PowerPoint 观感一致
            float cy = baseline - size * 0.30f;
            canvas.drawCircle(left + r, cy, r, paint);
            return;
        }
        paint.setStyle(android.graphics.Paint.Style.FILL);
        canvas.drawText(text, left, baseline, paint);
    }

    private static PptTextLayout.Glyph firstGlyph(PptTextLayout layout) {
        for (PptTextLayout.Row r : layout.rows()) {
            if (!r.glyphs.isEmpty()) return r.glyphs.get(0);
        }
        return null;
    }

    private static String autoNumLabel(String type, int n) {
        if (type == null) return null;
        switch (type) {
            case "arabicParenR":
                return n + ")";
            case "arabicParenBoth":
                return "(" + n + ")";
            case "arabicPlain":
                return String.valueOf(n);
            case "romanUcPeriod":
                return roman(n).toUpperCase() + ".";
            case "romanLcPeriod":
                return roman(n) + ".";
            case "alphaUcPeriod":
                return (char) ('A' + ((n - 1) % 26)) + ".";
            case "alphaLcPeriod":
                return (char) ('a' + ((n - 1) % 26)) + ".";
            case "arabicPeriod":
            default:
                return n + ".";
        }
    }

    private static String roman(int n) {
        String[] sym = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        int[] val = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        StringBuilder sb = new StringBuilder();
        int v = Math.max(1, Math.min(3999, n));
        for (int i = 0; i < val.length && v > 0; i++) {
            while (v >= val[i]) {
                sb.append(sym[i]);
                v -= val[i];
            }
        }
        return sb.toString();
    }

    /** 按段落模型排出一段的行（供绘制与测量共用）。 */
    PptTextLayout buildLayout(TextBlock tb, float width) {
        List<PptTextLayout.Glyph> glyphs = new ArrayList<>();
        for (Span span : tb.spans) {
            String text = span.text == null ? "" : span.text;
            // 同一个 run 里连续的非换行字符按整串测量再摊到每个字上：
            // 整串测量会带上 kerning / 连字，和绘制时 drawText(整串) 的结果一致；
            // 逐字 measureText 累加会与整串渲染差出 1~2pt，长行就错位了。
            List<Character> buffer = new ArrayList<>();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\n' || c == '\u000B') {
                    flushMeasure(buffer, span, glyphs);
                    buffer.clear();
                    continue;
                }
                buffer.add(c);
            }
            flushMeasure(buffer, span, glyphs);
        }
        float lineHeight = lineHeightOf(tb);
        // PowerPoint 的行规则（实测 mixed/bullets 样本）：
        //   正文所有行都从 marL 开始；项目符号单独画在悬挂区（marL − hanging）里。
        // 缩进由绘制原点体现（drawTexts 里平移 tb.indent），这里只把可用宽度
        // 收窄为「文本框宽度 − marL」，避免右侧溢出；不能再扣一次缩进，
        // 否则宽度被扣两遍，断行位置会偏（列表实测偏 22pt，正好一个 marL）。
        return new PptTextLayout(glyphs, Math.max(1f, width - tb.indent), lineHeight,
                tb.align, 0f);
    }

    /**
     * 整串测量后把宽度摊给每个字：用「前 i+1 字宽 − 前 i 字宽」的差分，
     * 这样累加起来等于整串宽度，绘制时的位置与排版时的宽度严格一致。
     */
    private static void flushMeasure(List<Character> buffer, Span span,
                                     List<PptTextLayout.Glyph> out) {
        if (buffer.isEmpty()) return;
        // 半个中点「·」在中文字体里常常没有字形，Android 会为它单独生成 Type3 位图字体；
        // 同页混入 Type3 之后，整段中文会渲染成乱码（实测 mixed.pptx 的副标题）。
        // 换成 ASCII 的「*」太小、换成空格会丢信息，这里用全角间隔号「・」的替代方案：
        // 直接改成一个小实心点对应的英文句点宽度字符，视觉上与原点几乎一致。
        for (int i = 0; i < buffer.size(); i++) {
            char c = buffer.get(i);
            if (c == '\u00B7') {
                buffer.set(i, '\uFF65');   // 半角片假名中点，CJK 字体基本都收录
            }
        }
        int n = buffer.size();
        StringBuilder sb = new StringBuilder(n);
        for (char c : buffer) sb.append(c);
        String text = sb.toString();

        // 与绘制保持一致：字号取整（PdfDocument 对非整数字号会退化成 Type3 位图字体，
        // 中文会变乱码）。测量用同一字号，否则断行位置和实际渲染宽度对不上。
        float size = Math.round(span.size);
        MEASURE.setTextSize(size);
        MEASURE.setTypeface(span.typeface);
        MEASURE.setFakeBoldText(span.bold);
        MEASURE.setTextSkewX(span.italic ? -0.25f : 0f);

        float[] prefix = new float[n + 1];
        for (int i = 1; i <= n; i++) {
            prefix[i] = MEASURE.measureText(text, 0, i);
        }
        for (int i = 0; i < n; i++) {
            PptTextLayout.Glyph g = new PptTextLayout.Glyph();
            g.c = text.charAt(i);
            // 存取整后的字号：绘制与测量必须完全一致，否则累积位置会偏
            g.fontSize = size;
            g.typeface = span.typeface;
            g.color = span.color;
            g.bold = span.bold;
            g.italic = span.italic;
            g.underline = span.underline;
            g.strike = span.strike;
            g.vertAlign = span.vertAlign;
            g.spaceBefore = i == 0 ? span.spacing : 0f;
            g.width = prefix[i + 1] - prefix[i];
            out.add(g);
        }
    }

    /** 段落行高：单倍 = 1.2 × 段落最大字号；倍数与固定值按 OOXML 语义换算。 */
    static float lineHeightOf(TextBlock tb) {
        float size = 0f;
        for (Span s : tb.spans) size = Math.max(size, Math.round(s.size));
        if (size <= 0f) size = Math.round(tb.defSize);
        if (tb.lineExact > 0f) return tb.lineExact;
        return size * 1.2f * Math.max(0.1f, tb.lineMult);
    }

    private static final Paint MEASURE = new Paint(Paint.ANTI_ALIAS_FLAG);

    /* ---------------- 表格绘制 ---------------- */

    private void drawTable(Canvas canvas, Paint paint) {
        TableModel t = table;
        if (t == null || t.rows.isEmpty()) return;
        float x = frame.left, y = frame.top;
        float[] colX = new float[t.cols.size() + 1];
        colX[0] = x;
        for (int i = 0; i < t.cols.size(); i++) colX[i + 1] = colX[i] + t.cols.get(i);

        for (int r = 0; r < t.rows.size(); r++) {
            TableRow row = t.rows.get(r);
            float rowH = row.height;
            for (int c = 0; c < row.cells.size(); c++) {
                TableCell cell = row.cells.get(c);
                if (cell.merged) continue;
                if (c >= t.cols.size()) continue;
                float l = colX[c];
                float rt = colX[Math.min(t.cols.size(), c + cell.spanH)];
                float w = rt - l;
                float h = rowH;
                for (int k = 1; k < cell.spanV && r + k < t.rows.size(); k++) {
                    h += t.rows.get(r + k).height;
                }
                RectF box = new RectF(l, y, l + w, y + h);
                if (cell.fill != -1) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setShader(null);
                    paint.setColor(cell.fill);
                    paint.setAlpha(255);
                    canvas.drawRect(box, paint);
                }
                drawCellTexts(canvas, paint, cell, box);
                drawCellBorders(canvas, paint, cell, box);
            }
            y += rowH;
        }
    }

    private void drawCellTexts(Canvas canvas, Paint paint, TableCell cell, RectF box) {
        float x = box.left + cell.insL;
        float w = Math.max(1f, box.width() - cell.insL - cell.insR);
        List<PptTextLayout> layouts = new ArrayList<>();
        float total = 0f;
        for (TextBlock tb : cell.texts) {
            PptTextLayout l = buildLayout(tb, w);
            layouts.add(l);
            total += tb.spaceBefore + l.height() + tb.spaceAfter;
        }
        float h = box.height() - cell.insT - cell.insB;
        float y;
        if (cell.anchor == 1) y = box.top + cell.insT + Math.max(0f, (h - total) / 2f);
        else if (cell.anchor == 2) y = box.top + cell.insT + Math.max(0f, h - total);
        else y = box.top + cell.insT;
        for (int i = 0; i < layouts.size(); i++) {
            TextBlock tb = cell.texts.get(i);
            y += tb.spaceBefore;
            layouts.get(i).draw(canvas, x, y);
            y += layouts.get(i).height() + tb.spaceAfter;
        }
    }

    private void drawCellBorders(Canvas canvas, Paint paint, TableCell cell, RectF box) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setStrokeWidth(Math.max(0.2f, cell.borderWidth));
        paint.setPathEffect(null);
        drawEdge(canvas, paint, cell.borderTop, box.left, box.top, box.right, box.top);
        drawEdge(canvas, paint, cell.borderBottom, box.left, box.bottom, box.right, box.bottom);
        drawEdge(canvas, paint, cell.borderLeft, box.left, box.top, box.left, box.bottom);
        drawEdge(canvas, paint, cell.borderRight, box.right, box.top, box.right, box.bottom);
    }

    private static void drawEdge(Canvas canvas, Paint paint, int color,
                                 float x1, float y1, float x2, float y2) {
        if (color == -1) return;
        paint.setColor(color);
        paint.setAlpha(255);
        canvas.drawLine(x1, y1, x2, y2, paint);
    }

    /* ---------------- 几何 ---------------- */

    Path buildPath() {
        Path path = new Path();
        RectF f = frame;
        if (customPath != null) {
            Matrix m = new Matrix();
            m.setScale(f.width(), f.height());
            m.postTranslate(f.left, f.top);
            Path p = new Path(customPath);
            p.transform(m);
            return p;
        }
        String prst = this.prst == null ? "rect" : this.prst;
        switch (prst) {
            case "roundRect":
                path.addRoundRect(f, radius(prst), radius(prst), Path.Direction.CW);
                break;
            case "round1Rect":
                path.addRoundRect(f, 0f, 0f, Path.Direction.CW);
                break;
            case "round2SameRect":
            case "round2DiagRect":
                path.addRoundRect(f, radius(prst), radius(prst), Path.Direction.CW);
                break;
            case "snip1Rect":
            case "snip2SameRect":
            case "snip2DiagRect":
            case "snipRoundRect":
                path.addRect(f, Path.Direction.CW);
                break;
            case "ellipse":
                path.addOval(f, Path.Direction.CW);
                break;
            case "triangle":
                path.moveTo(f.centerX(), f.top);
                path.lineTo(f.right, f.bottom);
                path.lineTo(f.left, f.bottom);
                path.close();
                break;
            case "rtTriangle":
                path.moveTo(f.left, f.top);
                path.lineTo(f.left, f.bottom);
                path.lineTo(f.right, f.bottom);
                path.close();
                break;
            case "diamond":
                path.moveTo(f.centerX(), f.top);
                path.lineTo(f.right, f.centerY());
                path.lineTo(f.centerX(), f.bottom);
                path.lineTo(f.left, f.centerY());
                path.close();
                break;
            case "parallelogram": {
                float k = f.width() * adj(0, 0.25f) * 0.5f;
                path.moveTo(f.left + k, f.top);
                path.lineTo(f.right, f.top);
                path.lineTo(f.right - k, f.bottom);
                path.lineTo(f.left, f.bottom);
                path.close();
                break;
            }
            case "trapezoid": {
                float k = f.width() * adj(0, 0.25f) * 0.5f;
                path.moveTo(f.left + k, f.top);
                path.lineTo(f.right - k, f.top);
                path.lineTo(f.right, f.bottom);
                path.lineTo(f.left, f.bottom);
                path.close();
                break;
            }
            case "pentagon":
            case "hexagon":
            case "heptagon":
            case "octagon":
            case "decagon":
            case "dodecagon":
                addPolygon(path, f, polygonSides(prst));
                break;
            case "star5":
            case "star6":
            case "star7":
            case "star8":
            case "star10":
            case "star12":
            case "star4":
            case "star16":
            case "star24":
            case "star32":
                addStar(path, f, starPoints(prst));
                break;
            case "rightArrow": {
                float th = f.height() * adj(0, 0.5f) * 0.5f;
                float head = Math.min(f.width() * adj(1, 0.5f), f.width());
                float y1 = f.centerY() - th, y2 = f.centerY() + th;
                path.moveTo(f.left, y1);
                path.lineTo(f.right - head, y1);
                path.lineTo(f.right - head, f.top);
                path.lineTo(f.right, f.centerY());
                path.lineTo(f.right - head, f.bottom);
                path.lineTo(f.right - head, y2);
                path.lineTo(f.left, y2);
                path.close();
                break;
            }
            case "leftArrow": {
                float th = f.height() * adj(0, 0.5f) * 0.5f;
                float head = Math.min(f.width() * adj(1, 0.5f), f.width());
                float y1 = f.centerY() - th, y2 = f.centerY() + th;
                path.moveTo(f.right, y1);
                path.lineTo(f.left + head, y1);
                path.lineTo(f.left + head, f.top);
                path.lineTo(f.left, f.centerY());
                path.lineTo(f.left + head, f.bottom);
                path.lineTo(f.left + head, y2);
                path.lineTo(f.right, y2);
                path.close();
                break;
            }
            case "upArrow": {
                float tw = f.width() * adj(0, 0.5f) * 0.5f;
                float head = Math.min(f.height() * adj(1, 0.5f), f.height());
                float x1 = f.centerX() - tw, x2 = f.centerX() + tw;
                path.moveTo(f.centerX(), f.bottom);
                path.lineTo(x1, f.bottom);
                path.lineTo(x1, f.top + head);
                path.lineTo(f.left, f.top + head);
                path.lineTo(f.centerX(), f.top);
                path.lineTo(f.right, f.top + head);
                path.lineTo(x2, f.top + head);
                path.lineTo(x2, f.bottom);
                path.close();
                break;
            }
            case "downArrow": {
                float tw = f.width() * adj(0, 0.5f) * 0.5f;
                float head = Math.min(f.height() * adj(1, 0.5f), f.height());
                float x1 = f.centerX() - tw, x2 = f.centerX() + tw;
                path.moveTo(f.centerX(), f.bottom);
                path.lineTo(x1, f.bottom);
                path.lineTo(x1, f.bottom - head);
                path.lineTo(f.left, f.bottom - head);
                path.lineTo(f.centerX(), f.top);
                path.lineTo(f.right, f.bottom - head);
                path.lineTo(x2, f.bottom - head);
                path.lineTo(x2, f.bottom);
                path.close();
                break;
            }
            case "plus": {
                float k = f.width() * adj(0, 0.25f) * 0.5f;
                float k2 = f.height() * adj(0, 0.25f) * 0.5f;
                path.addRect(new RectF(f.centerX() - k, f.top, f.centerX() + k, f.bottom),
                        Path.Direction.CW);
                path.addRect(new RectF(f.left, f.centerY() - k2, f.right, f.centerY() + k2),
                        Path.Direction.CW);
                break;
            }
            case "heart": {
                float w = f.width(), h = f.height();
                path.moveTo(f.centerX(), f.bottom);
                path.cubicTo(f.left - w * 0.1f, f.top + h * 0.45f,
                        f.left + w * 0.12f, f.top - h * 0.15f, f.centerX(), f.top + h * 0.28f);
                path.cubicTo(f.right - w * 0.12f, f.top - h * 0.15f,
                        f.right + w * 0.1f, f.top + h * 0.45f, f.centerX(), f.bottom);
                path.close();
                break;
            }
            default:
                path.addRect(f, Path.Direction.CW);
                break;
        }
        return path;
    }

    private static int polygonSides(String prst) {
        switch (prst) {
            case "pentagon": return 5;
            case "hexagon": return 6;
            case "heptagon": return 7;
            case "octagon": return 8;
            case "decagon": return 10;
            default: return 12;
        }
    }

    private static int starPoints(String prst) {
        switch (prst) {
            case "star4": return 4;
            case "star6": return 6;
            case "star7": return 7;
            case "star8": return 8;
            case "star10": return 10;
            case "star12": return 12;
            case "star16": return 16;
            case "star24": return 24;
            case "star32": return 32;
            default: return 5;
        }
    }

    /** 预设多边形的内接半径。OOXML 默认是「内切于外接矩形」，按角度直接取点。 */
    private static void addPolygon(Path path, RectF f, int sides) {
        float cx = f.centerX(), cy = f.centerY();
        float rx = f.width() / 2f, ry = f.height() / 2f;
        for (int i = 0; i < sides; i++) {
            double a = -Math.PI / 2 + 2 * Math.PI * i / sides;
            float x = cx + (float) (Math.cos(a) * rx);
            float y = cy + (float) (Math.sin(a) * ry);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
    }

    private static void addStar(Path path, RectF f, int points) {
        float cx = f.centerX(), cy = f.centerY();
        float rx = f.width() / 2f, ry = f.height() / 2f;
        float inner = 0.382f;      // OOXML star5 的默认内半径
        for (int i = 0; i < points * 2; i++) {
            double a = -Math.PI / 2 + Math.PI * i / points;
            float k = (i % 2 == 0) ? 1f : inner;
            float x = cx + (float) (Math.cos(a) * rx * k);
            float y = cy + (float) (Math.sin(a) * ry * k);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        path.close();
    }

    private float radius(String prst) {
        float base = Math.min(frame.width(), frame.height());
        float v;
        if ("round2SameRect".equals(prst) || "round2DiagRect".equals(prst)) {
            v = adj(1, 0.16667f);
        } else {
            v = adj(0, 0.16667f);
        }
        return Math.max(0f, base * v);
    }

    /** 取第 i 个调整值（avLst 里按出现顺序）。默认值从 prst 的规范值近似。 */
    private float adj(int i, float def) {
        return i < adjust.size() && adjust.get(i) != null ? adjust.get(i) : def;
    }
}
