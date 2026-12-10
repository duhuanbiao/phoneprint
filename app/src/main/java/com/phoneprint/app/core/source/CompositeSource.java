package com.phoneprint.app.core.source;

import android.graphics.Canvas;
import android.graphics.RectF;

import com.phoneprint.app.core.PrintDoc;

import java.util.ArrayList;
import java.util.List;

/** 多文件合并成一份文档，按顺序连续分页。 */
public class CompositeSource extends PrintDoc {

    private final List<PrintDoc> docs = new ArrayList<>();
    private final String title;
    private int[] startPage = new int[0];
    private int total = 0;
    private boolean reflowable = false;

    public CompositeSource(String title, List<PrintDoc> items) {
        this.title = title;
        for (PrintDoc d : items) {
            if (d == null) continue;
            docs.add(d);
            if (d.isReflowable()) reflowable = true;
        }
        rebuild();
    }

    private void rebuild() {
        startPage = new int[docs.size() + 1];
        int sum = 0;
        for (int i = 0; i < docs.size(); i++) {
            startPage[i] = sum;
            sum += Math.max(0, docs.get(i).pageCount());
        }
        startPage[docs.size()] = sum;
        total = sum;
    }

    @Override
    public String title() {
        return title;
    }

    @Override
    public boolean isReflowable() {
        return reflowable;
    }

    @Override
    public int pageCount() {
        rebuild();
        return Math.max(1, total);
    }

    private int docIndexFor(int page) {
        for (int i = 0; i < docs.size(); i++) {
            if (page >= startPage[i] && page < startPage[i + 1]) return i;
        }
        return docs.isEmpty() ? -1 : docs.size() - 1;
    }

    @Override
    public void configure(float contentWidthPt, float contentHeightPt) {
        super.configure(contentWidthPt, contentHeightPt);
        for (PrintDoc d : docs) {
            if (d.isReflowable()) d.configure(contentWidthPt, contentHeightPt);
        }
        rebuild();
    }

    @Override
    public float pageWidthPt(int index) {
        int i = docIndexFor(index);
        if (i < 0) return 595;
        return docs.get(i).pageWidthPt(index - startPage[i]);
    }

    @Override
    public float pageHeightPt(int index) {
        int i = docIndexFor(index);
        if (i < 0) return 842;
        return docs.get(i).pageHeightPt(index - startPage[i]);
    }

    @Override
    public void drawPage(int index, Canvas canvas, RectF dest, int dpi) {
        int i = docIndexFor(index);
        if (i < 0) return;
        docs.get(i).drawPage(index - startPage[i], canvas, dest, dpi);
    }

    @Override
    public void close() {
        for (PrintDoc d : docs) {
            try {
                d.close();
            } catch (Exception ignored) {
            }
        }
    }
}
