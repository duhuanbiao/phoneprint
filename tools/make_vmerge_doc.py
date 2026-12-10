"""用 Word COM 生成含纵向合并的 .doc 样本。

覆盖：纵向合并 3 行（第 1 列）、纵向合并 2 行（第 3 列），
以及“纵向 + 横向”复合合并，用于验证合并区的边界与高度累加。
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

        sel.Font.Size = 15
        sel.Font.Bold = True
        sel.TypeText("纵向合并测试")
        sel.TypeParagraph()
        sel.Font.Bold = False
        sel.Font.Size = 10.5
        sel.TypeText("第一列纵向合并 3 行；第三列纵向合并 2 行；末行横向合并。")
        sel.TypeParagraph()

        rows, cols = 4, 4
        table = doc.Tables.Add(sel.Range, rows, cols)
        table.Borders.InsideLineStyle = 1
        table.Borders.OutsideLineStyle = 1
        table.Borders.InsideLineWidth = 4
        table.Borders.OutsideLineWidth = 8
        table.Range.Font.Size = 10
        table.Range.ParagraphFormat.SpaceBefore = 0
        table.Range.ParagraphFormat.SpaceAfter = 0

        data = [
            ["项目", "月份", "备注", "负责人"],
            ["", "一月", "", "张三"],
            ["", "二月", "", "李四"],
            ["", "三月", "季度汇总", ""],
        ]
        for r in range(rows):
            for c in range(cols):
                if data[r][c]:
                    table.Cell(r + 1, c + 1).Range.Text = data[r][c]
        table.Rows.Item(1).Range.Font.Bold = True

        # 第 1 列纵向合并 1-3 行（第 1 行是表头，不并入）
        table.Cell(2, 1).Merge(table.Cell(4, 1))
        table.Cell(2, 1).Range.Text = "纵向合并三行"

        # 第 3 列纵向合并 2-3 行
        table.Cell(2, 3).Merge(table.Cell(3, 3))
        table.Cell(2, 3).Range.Text = "合并两行"

        # 末行横向合并 3-4 列
        table.Cell(4, 3).Merge(table.Cell(4, 4))

        doc.Content.InsertParagraphAfter()
        word.Selection.EndKey(6)
        word.Selection.Font.Bold = False
        word.Selection.Font.Size = 10.5
        word.Selection.TypeText("表格后的段落。")

        if os.path.exists(out_path):
            os.remove(out_path)
        doc.SaveAs(out_path, FileFormat=0)
        doc.Close(False)
        print("wrote", out_path, os.path.getsize(out_path), "bytes")
    finally:
        word.Quit()


if __name__ == "__main__":
    main(sys.argv[1])
