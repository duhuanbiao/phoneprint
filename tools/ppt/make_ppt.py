"""用 PowerPoint COM 生成真实 pptx 样本，并导出 PDF 作为版式基准。

注意：不要手搓 OOXML 当样本，PowerPoint 会判为损坏；必须让 PPT 自己写文件。
"""
import os
import win32com.client as win32

OUT = os.path.abspath(os.path.dirname(__file__))
PPT = win32.gencache.EnsureDispatch('PowerPoint.Application')


def new_deck(w=960, h=540):
    """w/h 单位 pt。返回 presentation（已设为 16:9 或给定尺寸）。"""
    pres = PPT.Presentations.Add()
    pres.PageSetup.SlideWidth = w
    pres.PageSetup.SlideHeight = h
    return pres


def add_slide(pres, layout=12):
    """12 = ppLayoutBlank，避免占位符自动排版干扰对照。"""
    return pres.Slides.Add(pres.Slides.Count + 1, layout)


def save(pres, name):
    path = os.path.join(OUT, name)
    if os.path.exists(path):
        os.remove(path)
    pres.SaveAs(path)
    pdf = os.path.join(OUT, name.replace('.pptx', '.pdf'))
    if os.path.exists(pdf):
        os.remove(pdf)
    pres.SaveAs(pdf, 32)          # ppSaveAsPDF
    pres.Close()
    print('saved', name, os.path.getsize(path), 'pdf', os.path.getsize(pdf))


def rgb(r, g, b):
    return r | (g << 8) | (b << 16)


# ---------- 1) 标题页：色块背景 + 大标题 + 副标题 ----------
pres = new_deck()
s = add_slide(pres)
s.FollowMasterBackground = False
s.Background.Fill.ForeColor.RGB = rgb(16, 32, 58)
band = s.Shapes.AddShape(1, 0, 300, 960, 240)      # msoShapeRectangle
band.Fill.ForeColor.RGB = rgb(37, 99, 235)
band.Line.Visible = False
t = s.Shapes.AddTextbox(1, 70, 150, 700, 100)
t.TextFrame.TextRange.Text = '手机打印产品说明'
t.TextFrame.TextRange.Font.Size = 44
t.TextFrame.TextRange.Font.Bold = True
t.TextFrame.TextRange.Font.Name = '微软雅黑'
t.TextFrame.TextRange.Font.Color.RGB = rgb(255, 255, 255)
sub = s.Shapes.AddTextbox(1, 72, 262, 700, 40)
sub.TextFrame.TextRange.Text = '手机直连打印机 · 2026 年 12 月'
sub.TextFrame.TextRange.Font.Size = 18
sub.TextFrame.TextRange.Font.Name = '微软雅黑'
sub.TextFrame.TextRange.Font.Color.RGB = rgb(226, 232, 240)
save(pres, 'title.pptx')

# ---------- 2) 多级项目符号 ----------
pres = new_deck()
s = add_slide(pres)
s.Background.Fill.ForeColor.RGB = rgb(255, 255, 255)
box = s.Shapes.AddTextbox(1, 60, 50, 840, 460)
tf = box.TextFrame
tf.WordWrap = True
tf.TextRange.Text = '打印能力清单\r一级：PDF 直传\r二级：保留矢量文字\r二级：240dpi 光栅化\r一级：Word 原版式\r二级：样式继承与编号\r二级：表格合并与跨页\r一级：PPT 版式还原\r三级：形状、图片、表格'
for i in range(1, tf.TextRange.Paragraphs().Count + 1):
    p = tf.TextRange.Paragraphs(i)
    txt = p.Text
    if txt.startswith('打印能力清单'):
        p.Font.Size = 28
        p.Font.Bold = True
        p.Font.Name = '微软雅黑'
        p.Font.Color.RGB = rgb(17, 17, 19)
        p.ParagraphFormat.Alignment = 1
        p.ParagraphFormat.SpaceAfter = 18
        p.IndentLevel = 1
    else:
        lvl = 2 if txt.startswith('二级') else (3 if txt.startswith('三级') else 1)
        p.IndentLevel = lvl
        p.Font.Size = 18 if lvl == 1 else (15 if lvl == 2 else 13)
        p.Font.Name = '微软雅黑'
        p.Font.Color.RGB = rgb(24, 24, 26) if lvl == 1 else rgb(80, 84, 92)
        p.ParagraphFormat.SpaceBefore = 6
        p.ParagraphFormat.SpaceAfter = 2
        p.ParagraphFormat.Bullet.Type = 1        # ppBulletUnnumbered
        p.ParagraphFormat.Bullet.Character = 8226
save(pres, 'bullets.pptx')

# ---------- 3) 表格 ----------
pres = new_deck()
s = add_slide(pres)
title = s.Shapes.AddTextbox(1, 60, 30, 840, 50)
title.TextFrame.TextRange.Text = '设备巡检记录'
title.TextFrame.TextRange.Font.Size = 26
title.TextFrame.TextRange.Font.Bold = True
title.TextFrame.TextRange.Font.Name = '微软雅黑'
title.TextFrame.TextRange.Font.Color.RGB = rgb(17, 17, 19)
shp = s.Shapes.AddTable(5, 4, 60, 110, 840, 300)
tbl = shp.Table
data = [
    ['序号', '设备名称', '巡检结果', '备注'],
    ['1', '空压机 A', '正常', '油位已补充'],
    ['2', '空压机 B', '异常', '异响待维修'],
    ['3', '冷却塔', '正常', '—'],
    ['4', '配电柜', '正常', '温度偏高'],
]
for r in range(1, 6):
    for c in range(1, 5):
        cell = tbl.Cell(r, c)
        cell.Shape.TextFrame.TextRange.Text = data[r - 1][c - 1]
        cell.Shape.TextFrame.TextRange.Font.Size = 13
        cell.Shape.TextFrame.TextRange.Font.Name = '微软雅黑'
        cell.Shape.TextFrame.TextRange.Font.Color.RGB = rgb(255, 255, 255) if r == 1 else rgb(24, 24, 26)
        cell.Shape.TextFrame.TextRange.ParagraphFormat.Alignment = 1 if r == 1 else 1
        cell.Shape.TextFrame.MarginLeft = 6
        cell.Shape.TextFrame.MarginRight = 6
        if r == 1:
            cell.Shape.Fill.ForeColor.RGB = rgb(37, 99, 235)
        else:
            cell.Shape.Fill.ForeColor.RGB = rgb(248, 250, 252) if r % 2 == 0 else rgb(255, 255, 255)
save(pres, 'table.pptx')

# ---------- 4) 形状、线条、颜色 ----------
pres = new_deck()
s = add_slide(pres)
def shape(kind, x, y, w, h, fill, line=None, radius=None, text=None, fs=14, fg=None):
    sh = s.Shapes.AddShape(kind, x, y, w, h)
    if fill is None:
        sh.Fill.Visible = False
    else:
        sh.Fill.ForeColor.RGB = fill
        sh.Fill.Visible = True
    if line is None:
        sh.Line.Visible = False
    else:
        sh.Line.ForeColor.RGB = line
        sh.Line.Weight = 1.5
        sh.Line.Visible = True
    if text:
        sh.TextFrame.TextRange.Text = text
        sh.TextFrame.TextRange.Font.Size = fs
        sh.TextFrame.TextRange.Font.Name = '微软雅黑'
        sh.TextFrame.TextRange.Font.Color.RGB = fg if fg is not None else rgb(24, 24, 26)
        sh.TextFrame.TextRange.ParagraphFormat.Alignment = 1
    return sh

shape(1, 50, 50, 260, 120, rgb(219, 234, 254), rgb(37, 99, 235), text='矩形 圆角 0')
r = shape(5, 350, 50, 260, 120, rgb(254, 226, 226), rgb(239, 68, 68), text='圆角矩形')
shape(9, 50, 210, 180, 120, rgb(220, 252, 231), rgb(34, 197, 94), text='椭圆')
shape(7, 270, 210, 180, 120, rgb(254, 249, 195), rgb(234, 179, 8), text='菱形')
tri = shape(8, 490, 210, 160, 120, rgb(237, 233, 254), rgb(139, 92, 246), text='三角形')
line = s.Shapes.AddLine(50, 380, 900, 380)
line.Line.ForeColor.RGB = rgb(100, 116, 139)
line.Line.Weight = 3
cap = s.Shapes.AddTextbox(1, 50, 396, 840, 30)
cap.TextFrame.TextRange.Text = '上面是一条 3pt 灰色直线，用于检查细线渲染与坐标'
cap.TextFrame.TextRange.Font.Size = 12
cap.TextFrame.TextRange.Font.Name = '微软雅黑'
cap.TextFrame.TextRange.Font.Color.RGB = rgb(100, 116, 139)
save(pres, 'shapes.pptx')

# ---------- 5) 图片：整页铺满 + 半幅 ----------
from PIL import Image, ImageDraw
img_path = os.path.join(OUT, 'photo.png')
im = Image.new('RGB', (1200, 800), (241, 245, 249))
d = ImageDraw.Draw(im)
for i in range(0, 1200, 40):
    d.line([(i, 0), (i, 800)], fill=(203, 213, 225), width=2)
d.rectangle([80, 80, 560, 400], fill=(37, 99, 235))
d.ellipse([620, 120, 1080, 580], fill=(250, 204, 21))
d.text((100, 620), 'TEST IMAGE 1200x800', fill=(15, 23, 42))
im.save(img_path)

pres = new_deck()
s = add_slide(pres)
s.Background.Fill.ForeColor.RGB = rgb(255, 255, 255)
s.Shapes.AddPicture(img_path, 0, -1, 0, 0, 960, 360)
cap = s.Shapes.AddTextbox(1, 40, 380, 880, 130)
cap.TextFrame.TextRange.Text = '上图：960×360 等比铺满，四边无裁切\r下图检查图片边界与非等比摆放'
cap.TextFrame.TextRange.Font.Size = 16
cap.TextFrame.TextRange.Font.Name = '微软雅黑'
cap.TextFrame.TextRange.Font.Color.RGB = rgb(30, 41, 59)
s.Shapes.AddPicture(img_path, 0, -1, 520, 470 - 0, 300, 150)
small = s.Shapes.AddPicture(img_path, 0, -1, 60, 330, 300, 150)
save(pres, 'picture.pptx')

# ---------- 6) 综合页：真实汇报风格 ----------
pres = new_deck()
s = add_slide(pres)
bar = s.Shapes.AddShape(1, 0, 0, 960, 8)
bar.Fill.ForeColor.RGB = rgb(37, 99, 235)
bar.Line.Visible = False
t = s.Shapes.AddTextbox(1, 56, 34, 700, 46)
t.TextFrame.TextRange.Text = '第三季度经营分析'
t.TextFrame.TextRange.Font.Size = 28
t.TextFrame.TextRange.Font.Bold = True
t.TextFrame.TextRange.Font.Name = '微软雅黑'
t.TextFrame.TextRange.Font.Color.RGB = rgb(15, 23, 42)
sub = s.Shapes.AddTextbox(1, 58, 82, 700, 28)
sub.TextFrame.TextRange.Text = '数据来源：财务系统 · 单位：万元'
sub.TextFrame.TextRange.Font.Size = 12
sub.TextFrame.TextRange.Font.Name = '微软雅黑'
sub.TextFrame.TextRange.Font.Color.RGB = rgb(100, 116, 139)
for i, (label, value, color) in enumerate([
        ('营业收入', '1,284', rgb(37, 99, 235)),
        ('毛利率', '38.6%', rgb(16, 185, 129)),
        ('新增客户', '216', rgb(245, 158, 11))]):
    card = s.Shapes.AddShape(5, 56 + i * 300, 130, 270, 110)
    card.Fill.ForeColor.RGB = rgb(248, 250, 252)
    card.Line.ForeColor.RGB = rgb(226, 232, 240)
    card.Line.Weight = 1
    card.TextFrame.TextRange.Text = label + '\r' + value
    tf = card.TextFrame.TextRange
    tf.Font.Name = '微软雅黑'
    tf.Font.Size = 13
    tf.Font.Color.RGB = rgb(100, 116, 139)
    tf.Paragraphs(2).Font.Size = 30
    tf.Paragraphs(2).Font.Bold = True
    tf.Paragraphs(2).Font.Color.RGB = color
    tf.ParagraphFormat.Alignment = 1
body = s.Shapes.AddTextbox(1, 56, 262, 480, 220)
body.TextFrame.TextRange.Text = '结论\r收入同比增长 12.4%，主要来自华东区\r毛利改善 2.1pt，采购成本下降\r客户结构仍偏重大客户，需继续拓展'
for i in range(1, 5):
    p = body.TextFrame.TextRange.Paragraphs(i)
    p.Font.Name = '微软雅黑'
    p.Font.Size = 22 if i == 1 else 14
    p.Font.Bold = i == 1
    p.Font.Color.RGB = rgb(15, 23, 42) if i == 1 else rgb(51, 65, 85)
    p.ParagraphFormat.SpaceAfter = 10 if i == 1 else 4
    if i > 1:
        p.ParagraphFormat.Bullet.Type = 1
        p.ParagraphFormat.Bullet.Character = 8226
        p.IndentLevel = 1
img2 = s.Shapes.AddPicture(img_path, 0, -1, 570, 262, 330, 220)
save(pres, 'mixed.pptx')

# ---------- 7) 4:3 与多页 ----------
pres = new_deck(720, 540)
for k in range(1, 4):
    s = add_slide(pres)
    s.Background.Fill.ForeColor.RGB = rgb(255, 255, 255)
    hd = s.Shapes.AddTextbox(1, 40, 36, 640, 50)
    hd.TextFrame.TextRange.Text = '第 %d 页标题' % k
    hd.TextFrame.TextRange.Font.Size = 26
    hd.TextFrame.TextRange.Font.Bold = True
    hd.TextFrame.TextRange.Font.Name = '宋体'
    hd.TextFrame.TextRange.Font.Color.RGB = rgb(17, 17, 19)
    body = s.Shapes.AddTextbox(1, 40, 110, 640, 320)
    body.TextFrame.TextRange.Text = ('这是第 %d 页的正文，字号 16pt，宋体，用于检查 4:3 版式下的换行与行距。' % k) + \
        '\r第二段：中文与数字 2026 混排时，自动间距应当只出现在汉字与数字之间。'
    for i in range(1, 3):
        p = body.TextFrame.TextRange.Paragraphs(i)
        p.Font.Size = 16
        p.Font.Name = '宋体'
        p.Font.Color.RGB = rgb(24, 24, 26)
        p.ParagraphFormat.SpaceAfter = 12
        p.ParagraphFormat.LineRuleWithin = 1      # msoTrue：使用倍数
        p.ParagraphFormat.SpaceWithin = 1.2
save(pres, 'four3.pptx')

PPT.Quit()
print('done')
