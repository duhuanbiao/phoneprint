package com.phoneprint.app.core;

import java.util.ArrayList;
import java.util.List;

/** 纸张规格，尺寸单位为 PDF 点（1/72 英寸）。 */
public final class PaperSize {

    public final String id;
    public final String label;
    public final String ippName;
    public final int wPt;
    public final int hPt;
    /** XQX（HP 主机型打印机）使用的 DMPAPER 纸型码。 */
    public final int xqxCode;

    private PaperSize(String id, String label, String ippName, int wPt, int hPt, int xqxCode) {
        this.id = id;
        this.label = label;
        this.ippName = ippName;
        this.wPt = wPt;
        this.hPt = hPt;
        this.xqxCode = xqxCode;
    }

    public String display() {
        return label;
    }

    public static final PaperSize A4 = new PaperSize("a4", "A4  210×297 mm", "iso_a4_210x297mm", 595, 842, 9);
    public static final PaperSize A5 = new PaperSize("a5", "A5  148×210 mm", "iso_a5_148x210mm", 420, 595, 11);
    public static final PaperSize A6 = new PaperSize("a6", "A6  105×148 mm", "iso_a6_105x148mm", 298, 420, 70);
    public static final PaperSize LETTER = new PaperSize("letter", "Letter  8.5×11 in", "na_letter_8.5x11in", 612, 792, 1);
    public static final PaperSize LEGAL = new PaperSize("legal", "Legal  8.5×14 in", "na_legal_8.5x14in", 612, 1008, 5);
    public static final PaperSize B5 = new PaperSize("b5", "B5  176×250 mm", "iso_b5_176x250mm", 499, 709, 13);
    public static final PaperSize PHOTO_4X6 = new PaperSize("photo4x6", "照片  4×6 in", "na_index-4x6_4x6in", 288, 432, 70);
    public static final PaperSize PHOTO_5X7 = new PaperSize("photo5x7", "照片  5×7 in", "na_5x7_5x7in", 360, 504, 70);

    public static final PaperSize[] ALL = {A4, A5, A6, LETTER, LEGAL, B5, PHOTO_4X6, PHOTO_5X7};

    public static PaperSize byId(String id) {
        if (id != null) {
            for (PaperSize p : ALL) {
                if (p.id.equals(id)) return p;
            }
        }
        return A4;
    }

    public static List<String> labels() {
        List<String> out = new ArrayList<>();
        for (PaperSize p : ALL) out.add(p.label);
        return out;
    }

    public static int indexOf(String id) {
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].id.equals(id)) return i;
        }
        return 0;
    }
}
