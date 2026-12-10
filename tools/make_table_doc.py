"""用 Word COM 生成含表格边框的 .doc 样本。

Word 生成的表格带完整 BRC（边框码）与合并信息，是表格渲染的可靠基准。
"""
import os
import sys

import win32com.client as win32


def main(out_path):
    word = win32.DispatchEx("Word.Application")
    word.Visible = False
    word.DisplayAlerts = 0
    try:
        doc = word.Documents.Add()
        sel = word.Selection

        sel.Font.Size = 16
        sel.Font.Bold = True
        sel.TypeText("表格边框测试")
        sel.TypeParagraph()
        sel.Font.Bold = False
        sel.Font.Size = 10.5
        sel.TypeText("外框粗实线，内部细实线，第四列无边框，末行合并后两列。")
        sel.TypeParagraph()

        table = doc.Tables.Add(sel.Range, 4, 4)
        table.Borders.InsideLineStyle = 1
        table.Borders.OutsideLineStyle = 1
        table.Borders.InsideLineWidth = 4
        table.Borders.OutsideLineWidth = 8
        table.Range.Font.Size = 10
        table.Range.ParagraphFormat.SpaceBefore = 0
        table.Range.ParagraphFormat.SpaceAfter = 0

        data = [
            ["序号", "物品名称", "规格", "备注"],
            ["1", "打印耗材", "CC388A", "无边框"],
            ["2", "A4 复印纸", "70g", "无边框"],
            ["3", "标签纸", "100 张", "无边框"],
        ]
        for r in range(4):
            for c in range(4):
                table.Cell(r + 1, c + 1).Range.Text = data[r][c]

        table.Rows.Item(1).Range.Font.Bold = True
        table.Columns.Item(4).Borders.Enable = 0
        table.Cell(4, 3).Merge(table.Cell(4, 4))

        doc.Content.InsertParagraphAfter()
        word.Selection.EndKey(6)
        word.Selection.Font.Bold = False
        word.Selection.Font.Size = 10.5
        word.Selection.TypeText("表格后的段落，用于验证分页与接续。")

        if os.path.exists(out_path):
            os.remove(out_path)
        doc.SaveAs(out_path, FileFormat=0)   # 0 = wdFormatDocument97
        doc.Close(False)
        print("wrote", out_path, os.path.getsize(out_path), "bytes")
    finally:
        word.Quit()


if __name__ == "__main__":
    main(sys.argv[1])
