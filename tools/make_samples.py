"""用 Word COM 生成真实样本文档（之前脚本手搓 XML 的文件 Word 会判为损坏）。"""
import os
import win32com.client as win32

OUT = os.path.abspath('samples')
os.makedirs(OUT, exist_ok=True)

word = win32.gencache.EnsureDispatch('Word.Application')
word.Visible = False
word.DisplayAlerts = 0


def new_doc():
    return word.Documents.Add()


def add_para(doc, text, size=10.5, bold=False, align=0, first_indent=0,
             space_after=0, style=None):
    """在文档末尾追加一段，带格式。

    Word COM 的 Content 始终指向整个正文，必须用 Ranges.Add 在末尾插入，
    否则每段都会覆盖上一段（之前就是这么把内容写没的）。
    """
    # 关键：doc.Content 的 Range.Text = 会替换整篇正文。
    # 正确做法是把光标折到末尾、插入空段，再对【该段自身的 Range】TypeText。
    rng = doc.Content
    rng.Collapse(0)          # wdCollapseEnd = 0
    rng.InsertParagraphAfter()
    p = doc.Paragraphs(doc.Paragraphs.Count)
    r = p.Range
    r.Text = text
    r.Font.Size = size
    r.Font.Bold = bold
    r.Font.Name = '等线'
    r.Font.NameFarEast = '等线'
    p.Format.Alignment = align
    p.Format.FirstLineIndent = first_indent
    p.Format.SpaceAfter = space_after
    p.Format.SpaceBefore = 0
    return p


def save(doc, name):
    path = os.path.join(OUT, name)
    if os.path.exists(path):
        os.remove(path)
    doc.SaveAs(path, FileFormat=16)   # wdFormatDocumentDefault = docx
    doc.Close(False)
    print('saved', name, os.path.getsize(path))


# 1) 长中文正文：多段落 + 首行缩进 + 两端对齐（考验标点压缩与断行）
doc = new_doc()
add_para(doc, '关于开展第三季度安全生产大检查的通知', size=18, bold=True, align=1)
add_para(doc, '', size=10.5)
body = [
    '为深入贯彻落实上级关于安全生产工作的决策部署，进一步压实各级责任，切实防范和遏制各类事故发生，'
    '经研究决定，自即日起在全公司范围内开展第三季度安全生产大检查，现将有关事项通知如下。',
    '本次检查坚持“全覆盖、零容忍、严执法、重实效”的原则，重点检查生产车间、仓储物流、配电房、'
    '消防通道、危化品存放点等关键部位，对发现的隐患实行清单化管理，明确整改责任人和完成时限。',
    '各部门要高度重视，主要负责人亲自部署、亲自督办，确保检查不留死角、不走过场。'
    '对整改不力、敷衍塞责的，将严肃追责问责，并纳入年度考核。',
    '请各部门于本月底前将检查情况书面报送安全管理部，联系人：张伟，联系电话：0571-88886666。',
]
for t in body:
    add_para(doc, t, size=12, first_indent=24, align=3)
add_para(doc, '', size=12)
add_para(doc, '杭州某某科技有限公司', size=12, align=2)
add_para(doc, '2026年7月15日', size=12, align=2)
save(doc, 'notice.docx')

# 2) 表格：多行多列 + 表头 + 合并
doc = new_doc()
add_para(doc, '设备巡检记录表', size=16, bold=True, align=1)
rng = doc.Content
rng.Collapse(0)
rng.InsertParagraphAfter()
table = doc.Tables.Add(doc.Paragraphs(doc.Paragraphs.Count).Range, 6, 4)
table.Borders.InsideLineStyle = 1
table.Borders.OutsideLineStyle = 1
data = [
    ['序号', '设备名称', '巡检结果', '备注'],
    ['1', '空压机 A', '正常', '油位已补充'],
    ['2', '空压机 B', '异常', '异响待维修'],
    ['3', '冷却塔', '正常', ''],
    ['4', '配电柜', '正常', '温度偏高'],
    ['5', '输送带', '正常', ''],
]
for i, row in enumerate(data):
    for j, v in enumerate(row):
        cell = table.Cell(i + 1, j + 1)
        cell.Range.Text = v
        cell.Range.Font.Size = 10.5
        cell.Range.Font.Name = '等线'
        cell.Range.ParagraphFormat.Alignment = 1 if i == 0 else 0
        cell.Range.Font.Bold = (i == 0)
add_para(doc, '注：巡检结果异常的设备须在 24 小时内完成维修并复检。', size=10.5)
save(doc, 'table.docx')

# 3) 列表：多级编号
doc = new_doc()
add_para(doc, '打印任务处理流程', size=16, bold=True, align=1)
items = [
    (1, '接收任务：读取用户选中的文件并识别类型。'),
    (1, '解析内容：PDF 直接光栅化，Word 按版式重排。'),
    (2, 'docx 走 DocxDoc，保留样式与表格。'),
    (2, 'doc 走 POI，保留段落与编号。'),
    (1, '提交打印：按协议下发到打印机。'),
]
for lvl, t in items:
    rng = doc.Content
    rng.Collapse(0)
    rng.InsertParagraphAfter()
    p = doc.Paragraphs(doc.Paragraphs.Count)
    p.Range.Text = t
    p.Range.Font.Size = 10.5
    p.Range.Font.Name = '等线'
    p.Format.LeftIndent = 21 * (lvl - 1)
    p.Format.FirstLineIndent = -21
save(doc, 'list.docx')

word.Quit()
print('done')
