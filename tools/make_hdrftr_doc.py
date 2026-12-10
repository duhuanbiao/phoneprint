"""用 Word COM 生成含页眉页脚的 .doc 样本。

覆盖：页眉右对齐文字 + 页脚居中「第 X 页 / 共 Y 页」域，
以及奇偶页不同的设置（odd/even 分开）。
"""
import os
import sys

import win32com.client as win32

WD_ALIGN_RIGHT = 2
WD_ALIGN_CENTER = 1
WD_FIELD_PAGE = 33
WD_FIELD_NUMPAGES = 26


def main(out_path):
    word = win32.DispatchEx("Word.Application")
    word.Visible = False
    word.DisplayAlerts = 0
    try:
        doc = word.Documents.Add()
        sel = word.Selection

        # 启用奇偶页不同
        doc.PageSetup.OddAndEvenPagesHeaderFooter = True
        doc.PageSetup.DifferentFirstPageHeaderFooter = False

        # 页眉：奇数页右对齐
        hdr = doc.Sections(1).Headers(1)   # 1 = wdHeaderFooterPrimary
        hr = hdr.Range
        hr.Font.Size = 9
        hr.Font.Color = 0x808080
        hr.ParagraphFormat.Alignment = WD_ALIGN_RIGHT
        hr.Text = "内部资料 · 请勿外传"
        # 加一条下边框
        hr.ParagraphFormat.Borders(-3).LineStyle = 1   # wdBorderBottom

        # 页脚：奇数页居中「第 X 页 / 共 Y 页」
        ftr = doc.Sections(1).Footers(1)
        fr = ftr.Range
        fr.Font.Size = 9
        fr.ParagraphFormat.Alignment = WD_ALIGN_CENTER
        fr.Text = ""
        fr.InsertAfter("第 ")
        doc.Fields.Add(fr, WD_FIELD_PAGE, "", False)
        fr.InsertAfter(" 页 / 共 ")
        doc.Fields.Add(fr, WD_FIELD_NUMPAGES, "", False)
        fr.InsertAfter(" 页")

        # 正文：多段文字，确保产生 2 页以上
        sel.Font.Size = 15
        sel.Font.Bold = True
        sel.TypeText("页眉页脚测试")
        sel.TypeParagraph()
        sel.Font.Bold = False
        sel.Font.Size = 10.5
        for i in range(1, 5):
            sel.TypeText("第 %d 段正文。这里是用于撑开页面的填充文字，"
                         "目的是让文档产生多页，以便检查页眉与页脚在每一页是否都正确出现。"
                         "内容本身没有实际意义。" % i)
            sel.TypeParagraph()
        for i in range(5, 130):
            sel.TypeText("第 %d 段正文，继续填充页面以保证分页。" % i)
            sel.TypeParagraph()

        if os.path.exists(out_path):
            os.remove(out_path)
        doc.SaveAs(out_path, FileFormat=0)
        doc.Close(False)
        print("wrote", out_path, os.path.getsize(out_path), "bytes")
    finally:
        word.Quit()


if __name__ == "__main__":
    main(sys.argv[1])
