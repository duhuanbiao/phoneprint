package com.phoneprint.app.core.source;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

import com.phoneprint.app.core.PrintDoc;

import java.util.ArrayList;
import java.util.List;

/**
 * 可重排的文本内容：文本、剪贴板、Word 正文、PPT 大纲、网页正文都落到这里。
 * 会按纸张内容区自动分页，跨页段落按行拆分。
 */
public class TextSource extends PrintDoc {

    public static final int BODY = 0;
    public static final int H1 = 1;
    public static final int H2 = 2;
    public static final int BULLET = 3;
    public static final int CODE = 4;
    public static final int SPACER = 5;
    public static final int PAGE_BREAK = 6;
    public static final int QUOTE = 7;

    public static class Block {
        public final String text;
        public final int style;

        public Block(String text, int style) {
            this.text = text;
            this.style = style;
        }
    }

    private final List<Block> blocks = new ArrayList<>();
    private final String title;

    private final TextPaint bodyPaint;
    private final TextPaint h1Paint;
    private final TextPaint h2Paint;
    private final TextPaint codePaint;
    private final TextPaint quotePaint;

    private final List<StaticLayout> layouts = new ArrayList<>();
    private int[] pageBlock = new int[0];
    private int[] pageLine = new int[0];
    private float laidOutWidth = -1;
    private float laidOutHeight = -1;

    public TextSource(String title, String text) {
        this.title = title;
        this.bodyPaint = paint(10.5f, Color.rgb(24, 24, 26), false);
        this.h1Paint = paint(19f, Color.rgb(17, 17, 19), true);
        this.h2Paint = paint(13.5f, Color.rgb(17, 17, 19), true);
        this.codePaint = paint(9f, Color.rgb(40, 40, 44), false);
        this.codePaint.setTypeface(android.graphics.Typeface.MONOSPACE);
        this.quotePaint = paint(10.5f, Color.rgb(90, 86, 80), false);
        this.quotePaint.setTextSkewX(-0.16f);

        String normalized = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        for (String para : normalized.split("\n", -1)) {
            blocks.add(new Block(para, BODY));
        }
        trimTrailingSpacers();
    }

    public TextSource(String title, List<Block> input) {
        this(title, "");
        blocks.clear();
        if (input != null) {
            for (Block b : input) {
                if (b == null) continue;
                blocks.add(b);
            }
        }
        trimTrailingSpacers();
    }

    private void trimTrailingSpacers() {
        while (!blocks.isEmpty() && blocks.get(blocks.size() - 1).style == SPACER) {
            blocks.remove(blocks.size() - 1);
        }
        if (blocks.isEmpty()) blocks.add(new Block("", BODY));
    }

    private static TextPaint paint(float sizePt, int color, boolean bold) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTextSize(sizePt);
        p.setColor(color);
        p.setTypeface(android.graphics.Typeface.create("sans-serif",
                bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        return p;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public boolean isReflowable() {
        return true;
    }

    @Override
    public int pageCount() {
        ensureLayout();
        return Math.max(1, pageBlock.length);
    }

    @Override
    public float pageWidthPt(int index) {
        // 与排版宽度保持一致，否则绘制时按另一个宽度缩放会错位/溢出
        return laidOutWidth > 0 ? laidOutWidth : 595f;
    }

    @Override
    public float pageHeightPt(int index) {
        return laidOutHeight > 0 ? laidOutHeight : 842f;
    }

    @Override
    public void configure(float contentWidthPt, float contentHeightPt) {
        super.configure(contentWidthPt, contentHeightPt);
        if (Math.abs(contentWidthPt - laidOutWidth) > 0.5f
                || Math.abs(contentHeightPt - laidOutHeight) > 0.5f) {
            laidOutWidth = contentWidthPt;
            laidOutHeight = contentHeightPt;
            buildLayouts();
            paginate();
        }
    }

    private TextPaint paintFor(int style) {
        switch (style) {
            case H1:
                return h1Paint;
            case H2:
                return h2Paint;
            case CODE:
                return codePaint;
            case QUOTE:
                return quotePaint;
            default:
                return bodyPaint;
        }
    }

    private float indentFor(int style) {
        return style == BULLET ? 14f : 0f;
    }

    private float spacingBefore(int style) {
        switch (style) {
            case H1:
                return 12f;
            case H2:
                return 9f;
            case SPACER:
                return 0f;
            default:
                return 3.5f;
        }
    }

    private float spacingAfter(int style) {
        switch (style) {
            case H1:
                return 9f;
            case H2:
                return 6f;
            case SPACER:
                return 6f;
            default:
                return 1.5f;
        }
    }

    private void ensureLayout() {
        if (laidOutWidth <= 0) {
            configure(523, 750);
        }
    }

    private void buildLayouts() {
        layouts.clear();
        float width = Math.max(60f, laidOutWidth);
        for (Block b : blocks) {
            if (b.style == SPACER || b.style == PAGE_BREAK) {
                layouts.add(null);
                continue;
            }
            String text = b.text == null ? "" : b.text;
            if (b.style == BULLET && !text.startsWith("•")) text = "•  " + text;
            TextPaint p = paintFor(b.style);
            float w = width - indentFor(b.style);
            StaticLayout layout = StaticLayout.Builder
                    .obtain(text, 0, text.length(), p, (int) Math.max(1, w))
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, b.style == CODE ? 1.25f : 1.42f)
                    .setIncludePad(false)
                    .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                    .build();
            layouts.add(layout);
        }
    }

    private void paginate() {
        List<Integer> pb = new ArrayList<>();
        List<Integer> pl = new ArrayList<>();
        pb.add(0);
        pl.add(0);

        float y = 0f;
        int bi = 0;
        int line = 0;
        int guard = 0;
        while (bi < blocks.size() && guard++ < 20000) {
            Block b = blocks.get(bi);
            if (b.style == PAGE_BREAK) {
                bi++;
                line = 0;
                if (bi < blocks.size()) {
                    pb.add(bi);
                    pl.add(0);
                }
                y = 0;
                continue;
            }
            if (b.style == SPACER) {
                y += spacingAfter(SPACER);
                bi++;
                line = 0;
                continue;
            }
            StaticLayout layout = layouts.get(bi);
            if (layout == null) {
                bi++;
                line = 0;
                continue;
            }
            int lineCount = layout.getLineCount();
            float gap = (y <= 0.01f ? 0f : spacingBefore(b.style));
            float available = laidOutHeight - y - gap;
            float blockHeight = layout.getLineBottom(lineCount - 1) - layout.getLineTop(line);

            if (blockHeight <= available + 0.5f) {
                y += gap + blockHeight + spacingAfter(b.style);
                bi++;
                line = 0;
                continue;
            }
            int fit = linesFitting(layout, line, available);
            if (fit <= 0) {
                if (y <= 0.01f) {
                    fit = Math.min(1, lineCount - line);
                } else {
                    pb.add(bi);
                    pl.add(line);
                    y = 0f;
                    continue;
                }
            }
            line += fit;
            if (line >= lineCount) {
                bi++;
                line = 0;
            }
            if (bi < blocks.size()) {
                pb.add(bi);
                pl.add(line);
            }
            y = 0f;
        }

        pageBlock = new int[pb.size()];
        pageLine = new int[pl.size()];
        for (int i = 0; i < pb.size(); i++) {
            pageBlock[i] = pb.get(i);
            pageLine[i] = pl.get(i);
        }
    }

    private int linesFitting(StaticLayout layout, int startLine, float available) {
        int count = layout.getLineCount();
        float top = layout.getLineTop(startLine);
        int fit = 0;
        for (int i = startLine; i < count; i++) {
            if (layout.getLineBottom(i) - top > available) break;
            fit++;
        }
        return fit;
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        ensureLayout();
        if (pageBlock.length == 0) return;
        int page = Math.max(0, Math.min(index, pageBlock.length - 1));
        int bi = pageBlock[page];
        int line = pageLine[page];

        canvas.save();
        canvas.clipRect(dest);
        canvas.translate(dest.left, dest.top);

        float y = 0f;
        int guard = 0;
        while (bi < blocks.size() && y < laidOutHeight && guard++ < 4000) {
            Block b = blocks.get(bi);
            if (b.style == PAGE_BREAK) break;
            if (b.style == SPACER) {
                y += spacingAfter(SPACER);
                bi++;
                line = 0;
                continue;
            }
            StaticLayout layout = layouts.get(bi);
            if (layout == null) {
                bi++;
                line = 0;
                continue;
            }
            int lineCount = layout.getLineCount();
            float gap = (y <= 0.01f ? 0f : spacingBefore(b.style));
            float available = laidOutHeight - y - gap;
            int fit = linesFitting(layout, line, available);
            if (fit <= 0) break;

            canvas.save();
            canvas.translate(indentFor(b.style), y + gap - layout.getLineTop(line));
            layout.draw(canvas);
            canvas.restore();

            float blockHeight = layout.getLineBottom(lineCount - 1) - layout.getLineTop(line);
            if (fit >= lineCount - line) {
                y += gap + blockHeight + spacingAfter(b.style);
                bi++;
                line = 0;
            } else {
                break;
            }
        }

        // 页码
        if (pageBlock.length > 1) {
            TextPaint footer = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            footer.setTextSize(8f);
            footer.setColor(Color.rgb(150, 146, 138));
            String label = (page + 1) + " / " + pageBlock.length;
            canvas.drawText(label, laidOutWidth - footer.measureText(label),
                    laidOutHeight + 16f, footer);
        }
        canvas.restore();
    }

    public static List<Block> blocksFromPlainText(String text) {
        List<Block> out = new ArrayList<>();
        if (text == null) return out;
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String para : normalized.split("\n", -1)) {
            out.add(new Block(para, BODY));
        }
        return out;
    }

    public static String ellipsize(String s, TextPaint p, float width) {
        if (s == null) return "";
        return TextUtils.ellipsize(s, p, width, TextUtils.TruncateAt.END).toString();
    }
}
