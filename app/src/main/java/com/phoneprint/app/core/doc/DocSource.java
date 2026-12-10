package com.phoneprint.app.core.doc;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.UnderlineSpan;

import com.phoneprint.app.core.PrintDoc;

import java.util.ArrayList;
import java.util.List;

/**
 * .doc 的排版与绘制：沿用 docx 那套“按内容区宽度重排 + 分页”的思路，
 * 但模型只来自 HWPF，所以样式种类比 docx 少（没有编号定义、没有图片）。
 */
public final class DocSource extends PrintDoc {

    private static final class Line {
        Layout layout;
        android.graphics.Bitmap image;
        float imgW, imgH;
        boolean imageCentered;
        DocDocument.DocTable table;
        int tableStart, tableEnd;
        float tableWidth;
        float y;
        float height;
    }

    private static final class Page {
        final List<Line> lines = new ArrayList<>();
    }

    private final String docTitle;
    private final List<DocDocument.Para> paras;
    private final List<DocDocument.Block> docBlocks;
    private final DocDocument parsedDoc;
    private float lastTableY;
    private final List<Page> pages = new ArrayList<>();

    private float layoutWidth;
    private float layoutHeight;
    private float pageW = 595f;
    private float pageH = 842f;

    public DocSource(String title, byte[] file) throws Exception {
        this.docTitle = title;
        DocDocument parsed = DocDocument.parse(file);
        this.parsedDoc = parsed;
        this.paras = parsed.paragraphs();
        this.docBlocks = parsed.blocks();
    }

    @Override
    public String title() {
        return docTitle;
    }

    @Override
    public boolean isReflowable() {
        return true;
    }

    @Override
    public int pageCount() {
        return Math.max(1, pages.size());
    }

    @Override
    public float pageWidthPt(int index) {
        return pageW;
    }

    @Override
    public float pageHeightPt(int index) {
        return pageH;
    }

    @Override
    public void configure(float contentWidthPt, float contentHeightPt) {
        super.configure(contentWidthPt, contentHeightPt);
        // 宽和高都要比较：只比宽度会在“换成更高纸张/更大边距”时沿用旧高度，导致整篇挤成一页
        if (Math.abs(contentWidthPt - layoutWidth) < 0.5f
                && Math.abs(contentHeightPt - layoutHeight) < 0.5f
                && !pages.isEmpty()) {
            return;
        }
        layoutWidth = contentWidthPt;
        layoutHeight = contentHeightPt;
        pageW = contentWidthPt;
        pageH = contentHeightPt;
        layout(contentWidthPt, contentHeightPt);
    }

    private void layout(float width, float height) {
        pages.clear();
        Page page = new Page();
        float y = 0;
        List<DocDocument.Block> blocks = docBlocks;
        if (blocks.isEmpty()) {
            pages.add(page);
            return;
        }

        for (DocDocument.Block block : blocks) {
            if (block.table != null) {
                y = layoutTable(block.table, width, height, page, y);
                continue;
            }
            DocDocument.Para para = block.para;
            if (para.pageBreakBefore && !page.lines.isEmpty()) {
                pages.add(page);
                page = new Page();
                y = 0;
            }
            for (DocDocument.Run img : imagesOf(para)) {
                float h = img.imageH + para.spaceBefore;
                if (y + h > height && !page.lines.isEmpty()) {
                    pages.add(page);
                    page = new Page();
                    y = 0;
                }
                Line il = new Line();
                il.image = decode(img.image);
                if (il.image == null) {
                    il.image = DocImages.placeholder(Math.round(Math.max(24, img.imageW)),
                            Math.round(Math.max(18, img.imageH)));
                }
                il.imgW = Math.max(24, img.imageW);
                il.imgH = Math.max(18, img.imageH);
                il.imageCentered = para.align == DocDocument.ALIGN_CENTER;
                il.y = y;
                il.height = h;
                page.lines.add(il);
                y += h;
            }
            if (!hasText(para)) {
                y += para.spaceAfter;
                continue;
            }
            Layout layout = buildLayout(para, width);
            float h = layout.getHeight() + para.spaceBefore + para.spaceAfter;
            if (y + h > height && !page.lines.isEmpty()) {
                pages.add(page);
                page = new Page();
                y = 0;
            }
            Line line = new Line();
            line.layout = layout;
            line.y = y + para.spaceBefore;
            line.height = h;
            page.lines.add(line);
            y += h;
        }
        pages.add(page);
    }

    /** 表格排版：按行切片，超出当前页就换页；返回新的 y（-1 表示已换页）。 */
    private float layoutTable(DocDocument.DocTable table, float width, float height,
                              Page page, float y) {
        float scale = 1f;
        // 表格总宽 = 单行内所有单元格宽度之和（取最宽的行），不能跨行累加
        float total = 0;
        for (DocDocument.Row row : table.rows) {
            float rowW = 0;
            for (DocDocument.Cell cell : row.cells) rowW += cell.widthPt;
            total = Math.max(total, rowW);
        }
        if (total > width && total > 0) scale = width / total;

        int rows = table.rows.size();
        int start = 0;
        while (start < rows) {
            float usedH = 0;
            int end = start;
            while (end < rows) {
                float rh = rowHeight(table.rows.get(end), scale);
                if (y + usedH + rh > height && end > start) break;
                usedH += rh;
                end++;
            }
            if (end == start) end = start + 1;

            Line line = new Line();
            line.table = table;
            line.tableStart = start;
            line.tableEnd = end;
            line.tableWidth = scale;
            line.y = y;
            line.height = usedH;
            page.lines.add(line);
            y += usedH;

            start = end;
            if (start < rows) {
                pages.add(page);
                page = new Page();
                y = 0;
            }
        }
        return y;
    }

    private float rowHeight(DocDocument.Row row, float scale) {
        float h = 0;
        for (DocDocument.Cell cell : row.cells) {
            if (cell.vertMerged && !cell.firstVertMerged) continue;   // 续接格不决定高度
            float cellH = cellContentHeight(cell, scale);
            h = Math.max(h, cellH);
        }
        if (row.heightPt > 0) h = Math.max(h, row.heightPt);
        return Math.max(h, 10f) + Math.max(2f, row.gapPt);
    }

    private float cellContentHeight(DocDocument.Cell cell, float scale) {
        float cellH = 0;
        float w = cell.widthPt * scale - 6;
        for (DocDocument.Para para : cell.paras) {
            Layout layout = buildLayout(para, Math.max(20, w));
            cellH += layout.getHeight() + para.spaceBefore + para.spaceAfter;
        }
        return cellH;
    }

    /** 纵向合并的续接行数（0 表示不是合并起点）。 */
    private static int vSpan(DocDocument.DocTable table, int rowIndex, int colIndex) {
        if (rowIndex < 0 || rowIndex >= table.rows.size()) return 0;
        DocDocument.Row row = table.rows.get(rowIndex);
        if (colIndex < 0 || colIndex >= row.cells.size()) return 0;
        DocDocument.Cell cell = row.cells.get(colIndex);
        if (!cell.vertMerged || !cell.firstVertMerged) return 0;
        int span = 1;
        for (int r = rowIndex + 1; r < table.rows.size(); r++) {
            DocDocument.Row next = table.rows.get(r);
            if (colIndex >= next.cells.size()) break;
            DocDocument.Cell nc = next.cells.get(colIndex);
            if (nc.vertMerged && !nc.firstVertMerged) {
                span++;
            } else {
                break;
            }
        }
        return span;
    }

    /** 合并区覆盖的列数（横向合并）。 */
    private static int hSpan(DocDocument.Row row, int colIndex) {
        if (colIndex < 0 || colIndex >= row.cells.size()) return 1;
        DocDocument.Cell cell = row.cells.get(colIndex);
        if (cell.merged && !cell.firstMerged) return 0;
        return 1;
    }

    private static java.util.List<DocDocument.Run> imagesOf(DocDocument.Para para) {
        java.util.List<DocDocument.Run> out = new java.util.ArrayList<>();
        for (DocDocument.Run r : para.runs) {
            if (r.image != null) out.add(r);
        }
        return out;
    }

    private static boolean hasText(DocDocument.Para para) {
        for (DocDocument.Run r : para.runs) {
            if (r.image != null) continue;
            if (r.text == null) continue;
            if (!r.text.replace("\uFFFC", "").trim().isEmpty()) return true;
        }
        return false;
    }

    private static android.graphics.Bitmap decode(byte[] data) {
        return DocImages.decode(data);
    }

    private Layout buildLayout(DocDocument.Para para, float width) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (para.label != null && !para.label.isEmpty()) {
            int s0 = sb.length();
            sb.append(para.label).append("  ");
            sb.setSpan(new StyleSpan(android.graphics.Typeface.NORMAL), s0, sb.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        float baseSize = 10.5f;
        for (DocDocument.Run r : para.runs) {
            if (r.sizePt > baseSize) baseSize = r.sizePt;
        }
        for (DocDocument.Run run : para.runs) {
            if (run.image != null) continue;
            int start = sb.length();
            sb.append(run.text);
            if (run.bold) {
                sb.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.italic) {
                sb.setSpan(new StyleSpan(android.graphics.Typeface.ITALIC), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.underline) {
                sb.setSpan(new UnderlineSpan(), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.color != -1) {
                sb.setSpan(new ForegroundColorSpan(run.color), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.sizePt > 0) {
                sb.setSpan(new AbsoluteSizeSpan(Math.round(run.sizePt), true), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.superscript) {
                sb.setSpan(new SuperscriptSpan(), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (run.subscript) {
                sb.setSpan(new SubscriptSpan(), start, sb.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        if (sb.length() == 0) sb.append(" ");

        float left = Math.max(0, para.indentLeft);
        float first = left + para.firstLine;
        if (first < 0) first = 0;
        if (left > 0 || first > 0) {
            sb.setSpan(new LeadingMarginSpan.Standard(Math.round(first), Math.round(left)),
                    0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        float mult = 1f;
        float add = 0;
        if (para.lineSpacing > 0) {
            float natural = baseSize * 1.35f;
            if (para.lineSpacing > natural) add = para.lineSpacing - natural;
            else mult = Math.max(0.85f, para.lineSpacing / natural);
        }

        TextPaint paint = new TextPaint();
        paint.setTextSize(baseSize);
        paint.setAntiAlias(true);
        paint.setColor(Color.BLACK);

        Layout.Alignment alignment = para.align == DocDocument.ALIGN_CENTER
                ? Layout.Alignment.ALIGN_CENTER
                : para.align == DocDocument.ALIGN_RIGHT
                ? Layout.Alignment.ALIGN_OPPOSITE
                : Layout.Alignment.ALIGN_NORMAL;

        return StaticLayout.Builder
                .obtain(sb, 0, sb.length(), paint, (int) Math.max(30, width - left - para.indentRight))
                .setAlignment(alignment)
                .setLineSpacing(add, mult)
                .setIncludePad(false)
                .build();
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        if (pages.isEmpty()) layout(Math.max(120, configuredWidth()), Math.max(120, configuredHeight()));
        float scale = Math.min(dest.width() / pageW, dest.height() / pageH);
        canvas.save();
        canvas.translate(dest.left, dest.top);
        canvas.scale(scale, scale);
        if (index < pages.size()) {
            for (Line line : pages.get(index).lines) {
                canvas.save();
                canvas.translate(0, line.y);
                if (line.table != null) {
                    drawTableSlice(canvas, line, null);
                } else if (line.image != null) {
                    float x = line.imageCentered
                            ? Math.max(0, (pageW - line.imgW) / 2f) : 0f;
                    RectF dst = new RectF(x, 0, x + line.imgW, line.imgH);
                    canvas.drawBitmap(line.image, null, dst, null);
                } else if (line.layout != null) {
                    line.layout.draw(canvas);
                }
                canvas.restore();
            }
        }
        canvas.restore();
    }

    @Override
    public void drawDecorations(int index, Canvas canvas, RectF dest, int dpi) {
        if (parsedDoc == null) return;
        DocDocument.HdrFtr header = pickHeader(index);
        DocDocument.HdrFtr footer = pickFooter(index);
        if ((header == null || header.isEmpty()) && (footer == null || footer.isEmpty())) return;

        float scale = Math.max(0.1f, dest.width() / pageW);
        canvas.save();
        canvas.translate(dest.left, dest.top);
        canvas.scale(scale, scale);

        int total = Math.max(1, pageCount());
        if (header != null && !header.isEmpty()) {
            float y = -16f;
            for (DocDocument.Para para : header.paras) {
                Layout layout = hfLayout(para, pageW, index, total);
                canvas.save();
                canvas.translate(0, y);
                layout.draw(canvas);
                canvas.restore();
                y += layout.getHeight();
            }
        }
        if (footer != null && !footer.isEmpty()) {
            float contentH = dest.height() / scale;
            float totalH = 0;
            for (DocDocument.Para para : footer.paras) {
                totalH += hfLayout(para, pageW, index, total).getHeight();
            }
            float y = contentH + 6f;
            for (DocDocument.Para para : footer.paras) {
                Layout layout = hfLayout(para, pageW, index, total);
                canvas.save();
                canvas.translate(0, y);
                layout.draw(canvas);
                canvas.restore();
                y += layout.getHeight();
            }
        }
        canvas.restore();
    }

    private DocDocument.HdrFtr pickHeader(int index) {
        DocDocument d = parsedDoc;
        if (index == 0 && !d.firstHeader.isEmpty()) return d.firstHeader;
        if (d.oddEvenDifferent && index % 2 == 1 && !d.evenHeader.isEmpty()) return d.evenHeader;
        return d.oddHeader;
    }

    private DocDocument.HdrFtr pickFooter(int index) {
        DocDocument d = parsedDoc;
        if (index == 0 && !d.firstFooter.isEmpty()) return d.firstFooter;
        if (d.oddEvenDifferent && index % 2 == 1 && !d.evenFooter.isEmpty()) return d.evenFooter;
        return d.oddFooter;
    }

    /** 替换 PAGE / NUMPAGES 域，并按段落属性排版。 */
    private Layout hfLayout(DocDocument.Para src, float width, int index, int total) {
        DocDocument.Para copy = new DocDocument.Para();
        copy.align = src.align;
        copy.indentLeft = src.indentLeft;
        copy.indentRight = src.indentRight;
        copy.firstLine = src.firstLine;
        copy.spaceBefore = src.spaceBefore;
        copy.spaceAfter = src.spaceAfter;
        copy.lineSpacing = src.lineSpacing;
        for (DocDocument.Run r : src.runs) {
            DocDocument.Run n = new DocDocument.Run();
            n.bold = r.bold;
            n.italic = r.italic;
            n.underline = r.underline;
            n.sizePt = r.sizePt;
            n.color = r.color;
            n.superscript = r.superscript;
            n.subscript = r.subscript;
            n.text = substituteFields(r.text, index, total);
            copy.runs.add(n);
        }
        return buildLayout(copy, width);
    }

    /** 去掉域码，只保留结果；PAGE/NUMPAGES 用真实页码替换。 */
    private static String substituteFields(String raw, int index, int total) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        int depth = 0;
        boolean inResult = false;
        String pendingField = "";
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u0013') {
                depth++;
                inResult = false;
                pendingField = "";
                continue;
            }
            if (c == '\u0014') {
                if (depth > 0) inResult = true;
                continue;
            }
            if (c == '\u0015') {
                if (depth > 0) depth--;
                if (depth == 0) inResult = false;
                pendingField = "";
                continue;
            }
            if (depth > 0) {
                if (!inResult) {
                    pendingField += c;
                    continue;
                }
                String f = pendingField.trim().toUpperCase();
                if (f.contains("PAGE") && !f.contains("NUMPAGES")) {
                    out.append(index + 1);
                } else if (f.contains("NUMPAGES")) {
                    out.append(total);
                } else {
                    out.append(c);
                }
                continue;
            }
            out.append(c);
        }
        return out.toString().replace("\u0007", "");
    }

    private final android.graphics.Paint borderPaint = new android.graphics.Paint();

    /** 画表格切片：x 方向按列宽累加，y 方向按行高累加。 */
    private void drawTableSlice(Canvas canvas, Line line, Object unused) {
        DocDocument.DocTable table = line.table;
        float scale = line.tableWidth;
        float y = 0;
        borderPaint.setStyle(android.graphics.Paint.Style.STROKE);
        borderPaint.setStrokeCap(android.graphics.Paint.Cap.BUTT);
        for (int ri = line.tableStart; ri < line.tableEnd && ri < table.rows.size(); ri++) {
            DocDocument.Row row = table.rows.get(ri);
            float rh = rowHeight(row, scale);
            float x = 0;
            int cols = row.cells.size();
            for (int ci = 0; ci < cols; ci++) {
                DocDocument.Cell cell = row.cells.get(ci);
                float w = cell.widthPt * scale;
                boolean first = ci == 0;
                boolean last = ci == cols - 1;

                // 纵向合并：只在起点绘制，高度累加整个合并区
                if (cell.vertMerged && !cell.firstVertMerged) {
                    x += w;
                    continue;
                }
                float drawH = rh;
                int span = cell.vertMerged ? vSpan(table, ri, ci) : 0;
                if (span > 1) {
                    drawH = 0;
                    int endRow = Math.min(line.tableEnd, ri + span);
                    for (int r = ri; r < endRow; r++) {
                        drawH += rowHeight(table.rows.get(r), scale);
                    }
                    // 合并区超出当前切片（跨页）时，只画到切片末尾
                    if (endRow < ri + span) {
                        float rest = 0;
                        for (int r = ri; r < endRow; r++) rest += rowHeight(table.rows.get(r), scale);
                        drawH = Math.max(rh, rest);
                    }
                }
                drawCell(canvas, cell, row, x, y, w, drawH, first, last);
                x += w;
            }
            y += rh;
        }
    }

    private void drawCell(Canvas canvas, DocDocument.Cell cell, DocDocument.Row row,
                          float x, float y, float w, float h, boolean firstCol, boolean lastCol) {
        // Word 常把边框定义在“行”上（insideH/外框），单元格自身为空，这里按层级兜底
        DocDocument.CellBorder top = pick(cell.top, row.top);
        DocDocument.CellBorder bottom = pick(cell.bottom, row.bottom);
        DocDocument.CellBorder left = pick(cell.left, firstCol ? row.left : null);
        DocDocument.CellBorder right = pick(cell.right, lastCol ? row.right : null);
        if (top != null) stroke(canvas, top, x, y, x + w, y);
        if (bottom != null) stroke(canvas, bottom, x, y + h, x + w, y + h);
        if (left != null) stroke(canvas, left, x, y, x, y + h);
        if (right != null) stroke(canvas, right, x + w, y, x + w, y + h);

        float ty = y + 2;
        for (DocDocument.Para para : cell.paras) {
            Layout layout = buildLayout(para, Math.max(20, w - 6));
            canvas.save();
            canvas.translate(x + 3, ty);
            layout.draw(canvas);
            canvas.restore();
            ty += layout.getHeight();
        }
    }

    /** 单元格边框优先，缺失时用行边框兜底。 */
    private static DocDocument.CellBorder pick(DocDocument.CellBorder cell,
                                               DocDocument.CellBorder row) {
        if (cell != null && cell.visible()) return cell;
        if (row != null && row.visible()) return row;
        return null;
    }

    private void stroke(Canvas canvas, DocDocument.CellBorder b,
                        float x1, float y1, float x2, float y2) {
        borderPaint.setColor(b.color == -1 ? Color.BLACK : b.color);
        borderPaint.setStrokeWidth(Math.max(0.4f, b.widthPt));
        if (b.type == 3 || b.type == 4 || b.type == 6) {
            borderPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{3f, 2f}, 0));
        } else {
            borderPaint.setPathEffect(null);
        }
        canvas.drawLine(x1, y1, x2, y2, borderPaint);
    }
}
