package com.phoneprint.app.core.doc;

import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.usermodel.CharacterRun;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Word 97-2003（.doc）版式还原：基于 Apache POI HWPF 读取段落与字符属性。
 *
 * POI 负责二进制结构（FIB / FKP / CHPX / PAPX / 表格），这里只做模型转换，
 * 因此与 Word 的呈现差异主要来自渲染层而不是解析层。
 */
public final class DocDocument {

    public static final int ALIGN_LEFT = 0;
    public static final int ALIGN_CENTER = 1;
    public static final int ALIGN_RIGHT = 2;

    public static final class Run {
        public String text = "";
        public boolean bold;
        public boolean italic;
        public boolean underline;
        public float sizePt = 10.5f;
        public int color = -1;
        public boolean superscript;
        public boolean subscript;
        /** 内联图片（仅图片 run 有值）。 */
        public byte[] image;
        public float imageW;
        public float imageH;
    }

    public static final class Para {
        public final List<Run> runs = new ArrayList<>();
        public int align = ALIGN_LEFT;
        public float indentLeft;
        public float indentRight;
        public float firstLine;
        public float spaceBefore;
        public float spaceAfter;
        public float lineSpacing;
        public boolean pageBreakBefore;
        public int listLevel = -1;
        /** 已生成的编号文字（如 "1."、"a)"、"•"），空表示无编号。 */
        public String label = "";
        public boolean inTable;
        public boolean rowEnd;

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Run r : runs) sb.append(r.text);
            return sb.toString();
        }

        public boolean isEmpty() {
            return runs.isEmpty() || text().trim().isEmpty();
        }
    }

    /** 单元格边框：type 对应 Word 的 brcType（0 无、1 单线、3 双线、6 虚线…）。 */
    public static final class CellBorder {
        public int type;
        public float widthPt;
        public int color = -1;

        public boolean visible() {
            return type != 0 && widthPt > 0;
        }
    }

    public static final class Cell {
        public final List<Para> paras = new ArrayList<>();
        public float widthPt;
        public boolean merged;          // 横向合并（被并入左边单元格）
        public boolean firstMerged;     // 合并区起点
        public boolean vertMerged;
        public boolean firstVertMerged;
        public final CellBorder top = new CellBorder();
        public final CellBorder bottom = new CellBorder();
        public final CellBorder left = new CellBorder();
        public final CellBorder right = new CellBorder();
    }

    public static final class Row {
        public final List<Cell> cells = new ArrayList<>();
        public float heightPt;
        public float gapPt;
        public final CellBorder top = new CellBorder();
        public final CellBorder bottom = new CellBorder();
        public final CellBorder left = new CellBorder();
        public final CellBorder right = new CellBorder();
    }

    public static final class DocTable {
        public final List<Row> rows = new ArrayList<>();
        public int level;
    }

    private static final java.util.HashMap<Integer, int[]> LIST_COUNTERS = new java.util.HashMap<>();

    /** [MS-DOC] 中 lvlf.nfc 的 bullet 取值。 */
    private static final int BULLET_FMT = 23;

    private static String bulletFor(int ilvl, int ilfo) {
        String[] marks = {"•", "○", "▪"};
        int idx = (ilvl + ilfo) % marks.length;
        return marks[Math.abs(idx)];
    }

    /** 正文元素：要么是段落，要么是表格，保持文档原始顺序。 */
    public static final class Block {
        public final Para para;
        public final DocTable table;

        Block(Para para, DocTable table) {
            this.para = para;
            this.table = table;
        }
    }

    /** 页眉页脚：按页类型（奇数/偶数/首页）各一份，空表示未定义。 */
    public static final class HdrFtr {
        public final List<Para> paras = new ArrayList<>();

        public boolean isEmpty() {
            for (Para p : paras) {
                if (!p.text().replace("\u0007", "").trim().isEmpty()) return false;
                for (Run r : p.runs) {
                    if (r.image != null) return false;
                }
            }
            return paras.isEmpty();
        }
    }

    public final HdrFtr oddHeader = new HdrFtr();
    public final HdrFtr evenHeader = new HdrFtr();
    public final HdrFtr firstHeader = new HdrFtr();
    public final HdrFtr oddFooter = new HdrFtr();
    public final HdrFtr evenFooter = new HdrFtr();
    public final HdrFtr firstFooter = new HdrFtr();
    public boolean oddEvenDifferent;

    private final List<Para> paras;
    private final List<DocTable> tables;
    private final List<Block> blocks;

    private DocDocument(List<Para> paras, List<DocTable> tables, List<Block> blocks) {
        this.paras = paras;
        this.tables = tables;
        this.blocks = blocks;
    }

    public List<DocTable> tables() {
        return tables;
    }

    public List<Block> blocks() {
        return blocks;
    }

    public List<Para> paragraphs() {
        return paras;
    }

    /** 解析结果：正文段落（表格内的单元格文字不重复计入）+ 表格。 */
    public static DocDocument parse(byte[] file) throws Exception {
        LIST_COUNTERS.clear();
        HWPFDocument doc = new HWPFDocument(new ByteArrayInputStream(file));
        List<Para> out = new ArrayList<>();
        List<DocTable> tables = new ArrayList<>();
        List<Block> blocks = new ArrayList<>();
        try {
            Range range = doc.getRange();
            int count = range.numParagraphs();
            for (int i = 0; i < count; i++) {
                Paragraph p = range.getParagraph(i);
                Para para = convert(doc, p);
                if (para != null) applyNumbering(p, para);
                if (para == null) continue;
                // HWPF 用 \u0007 表示表格单元格/行结束，单独标记，不当作文字
                String t = para.text();
                if (t.indexOf('\u0007') >= 0) {
                    para.inTable = true;
                    para.rowEnd = t.trim().endsWith("\u0007");
                    cleanCellMark(para);
                }
                if (para.inTable || para.rowEnd) continue;   // 表格内容由 readTables 处理
                if (para.runs.isEmpty()) continue;
                out.add(para);
                blocks.add(new Block(para, null));
            }
            List<DocTable> found = readTables(doc, range);
            tables.addAll(found);
            for (DocTable t : found) blocks.add(new Block(null, t));
        } finally {
            try {
                doc.close();
            } catch (Exception ignored) {
            }
        }
        DocDocument result = new DocDocument(out, tables, blocks);
        readHeaderFooter(doc, result);
        return result;
    }

    private static void cleanCellMark(Para para) {
        for (int i = 0; i < para.runs.size(); i++) {
            Run r = para.runs.get(i);
            if (r.text == null) continue;
            r.text = r.text.replace("\u0007", "");
        }
        para.runs.removeIf(r -> r.text == null || r.text.isEmpty());
    }

    /**
     * 过滤 Word 域码。域码经常跨多个 run（指令一段、结果一段），
     * 因此 state[0]=域深度、state[1]=结果区标志，由调用方在段落内保持。
     */
    private static String filterFields(String raw, int[] state) {
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u0013') {
                state[0]++;
                state[1] = 0;
                continue;
            }
            if (c == '\u0014') {
                if (state[0] > 0) state[1] = 1;
                continue;
            }
            if (c == '\u0015') {
                if (state[0] > 0) state[0]--;
                if (state[0] == 0) state[1] = 0;
                continue;
            }
            if (state[0] > 0 && state[1] == 0) continue;   // 域指令，丢弃
            out.append(c);
        }
        return out.toString();
    }

    /** 页眉页脚：取 Range 逐段转换，丢弃 Word 追加的占位空段。 */
    private static void readHeaderFooter(HWPFDocument doc, DocDocument target) {
        try {
            org.apache.poi.hwpf.usermodel.HeaderStories hs =
                    new org.apache.poi.hwpf.usermodel.HeaderStories(doc);
            fill(hs.getOddHeaderSubrange(), target.oddHeader);
            fill(hs.getEvenHeaderSubrange(), target.evenHeader);
            fill(hs.getFirstHeaderSubrange(), target.firstHeader);
            fill(hs.getOddFooterSubrange(), target.oddFooter);
            fill(hs.getEvenFooterSubrange(), target.evenFooter);
            fill(hs.getFirstFooterSubrange(), target.firstFooter);
            target.oddEvenDifferent = !target.evenHeader.isEmpty()
                    || !target.evenFooter.isEmpty();
        } catch (Throwable ignored) {
        }
    }

    private static void fill(org.apache.poi.hwpf.usermodel.Range range, HdrFtr out) {
        if (range == null) return;
        try {
            int n = range.numParagraphs();
            for (int i = 0; i < n; i++) {
                // Word 会在末尾补一个 jc=3（两端对齐）的空段，不是用户内容
                org.apache.poi.hwpf.usermodel.Paragraph p = range.getParagraph(i);
                Para para = convert(null, p);
                if (para == null) continue;
                String plain = para.text().replace("\u0007", "").replace("\r", "");
                if (plain.trim().isEmpty() && i >= n - 1) continue;
                if (plain.trim().isEmpty()) continue;
                out.paras.add(para);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 抽取表格：行级边框 + 单元格宽度，合并靠 width 翻倍与 isMerged 标记表达。 */
    private static List<DocTable> readTables(HWPFDocument doc, Range range) {
        List<DocTable> out = new ArrayList<>();
        try {
            int i = 0;
            int paragraphs = range.numParagraphs();
            while (i < paragraphs) {
                Paragraph p = range.getParagraph(i);
                if (!p.isInTable()) {
                    i++;
                    continue;
                }
                org.apache.poi.hwpf.usermodel.Table t = range.getTable(p);
                if (t == null) {
                    i++;
                    continue;
                }
                DocTable table = new DocTable();
                table.level = t.getTableLevel();
                for (int ri = 0; ri < t.numRows(); ri++) {
                    org.apache.poi.hwpf.usermodel.TableRow tr = t.getRow(ri);
                    Row row = new Row();
                    row.heightPt = tr.getRowHeight() / 20f;
                    row.gapPt = tr.getGapHalf() / 20f;
                    copyBorder(tr.getLeftBorder(), row.left);
                    copyBorder(tr.getRightBorder(), row.right);
                    copyBorder(tr.getHorizontalBorder(), row.top);
                    copyBorder(tr.getBottomBorder(), row.bottom);
                    for (int ci = 0; ci < tr.numCells(); ci++) {
                        org.apache.poi.hwpf.usermodel.TableCell tc = tr.getCell(ci);
                        Cell cell = new Cell();
                        cell.widthPt = tc.getWidth() / 20f;
                        cell.merged = tc.isMerged();
                        cell.firstMerged = tc.isFirstMerged();
                        cell.vertMerged = tc.isVerticallyMerged();
                        cell.firstVertMerged = tc.isFirstVerticallyMerged();
                        copyBorder(tc.getBrcTop(), cell.top);
                        copyBorder(tc.getBrcBottom(), cell.bottom);
                        copyBorder(tc.getBrcLeft(), cell.left);
                        copyBorder(tc.getBrcRight(), cell.right);
                        // 单元格内段落（保留字符样式）
                        int cps = tc.numParagraphs();
                        for (int k = 0; k < cps; k++) {
                            Paragraph cp = tc.getParagraph(k);
                            Para cellPara = convert(doc, cp);
                            if (cellPara == null) continue;
                            String txt = cellPara.text().replace("\u0007", "").trim();
                            if (txt.isEmpty() && (k == cps - 1)) continue;   // 尾部的单元格标记段
                            cell.paras.add(cellPara);
                        }
                        row.cells.add(cell);
                    }
                    table.rows.add(row);
                }
                out.add(table);
                i += t.numParagraphs();
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void copyBorder(org.apache.poi.hwpf.usermodel.BorderCode src, CellBorder dst) {
        if (src == null) return;
        try {
            if (src.isEmpty()) return;
            dst.type = src.getBorderType();
            dst.widthPt = src.getLineWidth() / 8f;     // 线宽单位为 1/8 磅
            int ico = src.getColor();
            dst.color = ico == 0 ? -1 : colorOf(ico);
        } catch (Throwable ignored) {
        }
    }

    private static Para convert(HWPFDocument doc, Paragraph p) {
        Para para = new Para();
        try {
            para.align = alignOf(p.getJustification());
            para.indentLeft = p.getIndentFromLeft() / 20f;
            para.indentRight = p.getIndentFromRight() / 20f;
            para.firstLine = p.getFirstLineIndent() / 20f;
            para.spaceBefore = p.getSpacingBefore() / 20f;
            para.spaceAfter = p.getSpacingAfter() / 20f;
            org.apache.poi.hwpf.usermodel.LineSpacingDescriptor lsd = p.getLineSpacing();
            if (lsd != null) {
                int v = lsd.toInt();
                short dya = (short) (v & 0xFFFF);
                if (dya != 0) para.lineSpacing = Math.abs(dya) / 20f;
            }
            para.pageBreakBefore = p.pageBreakBefore();
            int ilvl = p.getIlvl();
            if (ilvl >= 0) para.listLevel = ilvl;
        } catch (Exception ignored) {
        }

        int runs;
        try {
            runs = p.numCharacterRuns();
        } catch (Exception e) {
            return para;
        }
        int[] field = new int[]{0, 0};   // [0]=域深度，[1]=是否已进入结果区
        for (int j = 0; j < runs; j++) {
            CharacterRun cr;
            try {
                cr = p.getCharacterRun(j);
            } catch (Exception e) {
                continue;
            }
            String raw = cr.text();
            if (raw == null || raw.isEmpty()) continue;

            // 图片优先判断：图片锚点字符不能被域过滤吃掉
            if (raw.indexOf('\u0001') >= 0 || raw.indexOf('\u0008') >= 0) {
                try {
                    org.apache.poi.hwpf.model.PicturesTable pictures = doc.getPicturesTable();
                    boolean hp = pictures != null && pictures.hasPicture(cr);
                    boolean he = pictures != null && pictures.hasEscherPicture(cr);
                    if (hp || he) {
                        org.apache.poi.hwpf.usermodel.Picture pic = pictures.extractPicture(cr, false);
                        if (pic != null && pic.getContent() != null && pic.getContent().length > 0) {
                            Run picRun = new Run();
                            picRun.text = "\uFFFC";
                            picRun.image = pic.getContent();
                            picRun.imageW = Math.max(1f, pic.getDxaGoal() > 0
                                    ? pic.getDxaGoal() / 20f : pic.getWidth() * 0.75f);
                            picRun.imageH = Math.max(1f, pic.getDyaGoal() > 0
                                    ? pic.getDyaGoal() / 20f : pic.getHeight() * 0.75f);
                            para.runs.add(picRun);
                            continue;

                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            // 域码跨 run 分布，用状态机逐字符过滤：\u0013 开始、\u0014 分隔、\u0015 结束
            String text = filterFields(raw, field);
            if (text.isEmpty()) continue;
            Run run = new Run();
            run.text = text;
            try {
                run.bold = cr.isBold();
                run.italic = cr.isItalic();
                run.underline = cr.getUnderlineCode() != 0;
                int half = cr.getFontSize();
                if (half > 0) run.sizePt = half / 2f;
                run.color = colorOf(cr.getColor());
                short ss = cr.getSubSuperScriptIndex();
                run.superscript = ss == 1;
                run.subscript = ss == 2;
            } catch (Exception ignored) {
            }
            para.runs.add(run);
        }
        return para;
    }

    /** 编号：按 ilfo 维护各级计数器，格式取自 ListLevel。 */
    private static void applyNumbering(Paragraph p, Para para) {
        try {
            if (!p.isInList()) return;
            int ilfo = p.getIlfo();
            char ilvl = (char) Math.max(0, Math.min(8, p.getIlvl()));
            if (ilfo <= 0) return;
            org.apache.poi.hwpf.usermodel.HWPFList list = p.getList();
            if (list == null) return;
            int[] counter = LIST_COUNTERS.get(ilfo);
            if (counter == null) {
                counter = new int[9];
                for (int i = 0; i < 9; i++) counter[i] = Math.max(1, list.getStartAt((char) i));
                LIST_COUNTERS.put(ilfo, counter);
            }
            String text = list.getNumberText(ilvl);
            int fmt = list.getNumberFormat(ilvl);
            if (fmt == BULLET_FMT) {
                // 项目符号的真实字形来自 Wingdings/Symbol，POI 取到的是替换字符，这里按级别给通用符号
                para.label = bulletFor(ilvl, ilfo);
            } else if (text == null || text.isEmpty() || text.indexOf('\u0000') < 0) {
                para.label = fmt == 0 ? (counter[ilvl] + ".") : "";
            } else {
                // 占位符是 \u0000，按级别替换成对应计数
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c == '\u0000') {
                        sb.append(formatNumber(fmt, counter[ilvl]));
                    } else {
                        sb.append(c);
                    }
                }
                para.label = sb.toString();
            }
            para.listLevel = ilvl;
            counter[ilvl]++;
            for (int i = ilvl + 1; i < 9; i++) counter[i] = Math.max(1, list.getStartAt((char) i));
        } catch (Throwable ignored) {
        }
    }

    private static String formatNumber(int fmt, int v) {
        switch (fmt) {
            case 1: return roman(v).toUpperCase();
            case 2: return roman(v);
            case 3: return letters(v).toUpperCase();
            case 4: return letters(v);
            case 5: return String.valueOf(v);
            case 6: return String.valueOf(v);
            case 7: return toChinese(v);
            case 8: return toChinese(v);
            case 9: return toChinese(v);
            case 10: return toChinese(v);
            default: return String.valueOf(v);
        }
    }

    private static String roman(int v) {
        if (v <= 0) return String.valueOf(v);
        int[] vals = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] syms = {"m", "cm", "d", "cd", "c", "xc", "l", "xl", "x", "ix", "v", "iv", "i"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vals.length && v > 0; i++) {
            while (v >= vals[i]) {
                sb.append(syms[i]);
                v -= vals[i];
            }
        }
        return sb.toString();
    }

    private static String letters(int v) {
        if (v <= 0) return String.valueOf(v);
        StringBuilder sb = new StringBuilder();
        int n = v;
        while (n > 0) {
            int r = (n - 1) % 26;
            sb.insert(0, (char) ('a' + r));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    private static String toChinese(int v) {
        String[] d = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        if (v <= 0) return String.valueOf(v);
        if (v < 10) return d[v];
        if (v < 20) return v == 10 ? "十" : "十" + d[v % 10];
        if (v < 100) {
            int t = v / 10, r = v % 10;
            return d[t] + "十" + (r == 0 ? "" : d[r]);
        }
        return String.valueOf(v);
    }

    private static int alignOf(int jc) {
        switch (jc) {
            case 1: return ALIGN_CENTER;
            case 2: return ALIGN_RIGHT;
            default: return ALIGN_LEFT;
        }
    }

    private static int colorOf(int ico) {
        switch (ico) {
            case 0: return -1;
            case 1: return 0xFF000000;
            case 2: return 0xFF0000FF;
            case 3: return 0xFF00FFFF;
            case 4: return 0xFF00FF00;
            case 5: return 0xFFFF00FF;
            case 6: return 0xFFFF0000;
            case 7: return 0xFFFFFF00;
            default: return -1;
        }
    }
}
