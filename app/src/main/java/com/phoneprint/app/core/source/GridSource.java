package com.phoneprint.app.core.source;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;

import com.phoneprint.app.core.PrintDoc;

import java.util.ArrayList;
import java.util.List;

/** 表格内容（Excel 工作表 / CSV），按列宽等分绘制，超长文本截断。 */
public class GridSource extends PrintDoc {

    private final List<String[]> rows;
    private final String title;
    private final TextPaint cell = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint head = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint headFill = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float laidOutWidth = -1;
    private float laidOutHeight = -1;
    private float[] colWidths = new float[0];
    private int rowsPerPage = 1;
    private int pageTotal = 1;

    private static final float ROW_H = 17f;
    private static final float HEAD_H = 19f;

    public GridSource(String title, List<String[]> rows) {
        this.title = title;
        this.rows = rows == null ? new ArrayList<String[]>() : rows;
        cell.setTextSize(8.5f);
        cell.setColor(Color.rgb(28, 28, 30));
        head.setTextSize(8.5f);
        head.setColor(Color.rgb(28, 28, 30));
        head.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(0.5f);
        linePaint.setColor(Color.rgb(205, 200, 190));
        headFill.setColor(Color.rgb(244, 240, 232));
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
        return pageTotal;
    }

    @Override
    public float pageWidthPt(int index) {
        return 595;
    }

    @Override
    public float pageHeightPt(int index) {
        return 842;
    }

    private void ensureLayout() {
        if (laidOutWidth <= 0) configure(523, 750);
    }

    @Override
    public void configure(float contentWidthPt, float contentHeightPt) {
        super.configure(contentWidthPt, contentHeightPt);
        if (Math.abs(contentWidthPt - laidOutWidth) < 0.5f
                && Math.abs(contentHeightPt - laidOutHeight) < 0.5f) {
            return;
        }
        laidOutWidth = Math.max(80f, contentWidthPt);
        laidOutHeight = Math.max(80f, contentHeightPt);
        computeColumns();
        float usable = Math.max(40f, laidOutHeight - HEAD_H);
        // 每页多留一行给重复表头
        rowsPerPage = Math.max(1, (int) Math.floor(usable / ROW_H) - 1);
        int bodyRows = Math.max(0, rows.size() - 1);
        pageTotal = Math.max(1, (int) Math.ceil(bodyRows / (float) rowsPerPage));
    }

    private void computeColumns() {
        int cols = 1;
        for (String[] r : rows) cols = Math.max(cols, r.length);
        cols = Math.min(cols, 12);
        float[] weights = new float[cols];
        for (int c = 0; c < cols; c++) weights[c] = 1f;
        int sample = Math.min(rows.size(), 400);
        for (int r = 0; r < sample; r++) {
            String[] row = rows.get(r);
            for (int c = 0; c < cols && c < row.length; c++) {
                String v = row[c] == null ? "" : row[c];
                weights[c] = Math.max(weights[c], Math.min(28f, v.length()));
            }
        }
        float sum = 0f;
        for (float w : weights) sum += w;
        colWidths = new float[cols];
        for (int c = 0; c < cols; c++) {
            colWidths[c] = laidOutWidth * (weights[c] / sum);
        }
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        ensureLayout();
        if (rows.isEmpty()) return;
        canvas.save();
        canvas.clipRect(dest);
        canvas.translate(dest.left, dest.top);

        String[] header = rows.get(0);
        float y = 0f;
        drawRow(canvas, header, y, HEAD_H, true);
        y += HEAD_H;

        int start = 1 + index * rowsPerPage;
        for (int r = start; r < rows.size() && r < start + rowsPerPage; r++) {
            drawRow(canvas, rows.get(r), y, ROW_H, false);
            y += ROW_H;
        }

        if (pageTotal > 1) {
            TextPaint footer = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            footer.setTextSize(7.5f);
            footer.setColor(Color.rgb(150, 146, 138));
            String label = (index + 1) + " / " + pageTotal;
            canvas.drawText(label, laidOutWidth - footer.measureText(label), laidOutHeight + 14f, footer);
        }
        canvas.restore();
    }

    private void drawRow(Canvas canvas, String[] row, float top, float height, boolean isHeader) {
        float x = 0f;
        if (isHeader) canvas.drawRect(0, top, laidOutWidth, top + height, headFill);
        for (int c = 0; c < colWidths.length; c++) {
            String value = c < row.length && row[c] != null ? row[c] : "";
            TextPaint p = isHeader ? head : cell;
            CharSequence shown = TextUtils.ellipsize(value, p, Math.max(4f, colWidths[c] - 4f),
                    TextUtils.TruncateAt.END);
            canvas.drawText(shown.toString(), x + 2f, top + height - 5f, p);
            canvas.drawLine(x, top, x, top + height, linePaint);
            x += colWidths[c];
        }
        canvas.drawLine(0, top, laidOutWidth, top, linePaint);
        canvas.drawLine(0, top + height, laidOutWidth, top + height, linePaint);
        canvas.drawLine(laidOutWidth, top, laidOutWidth, top + height, linePaint);
    }
}
