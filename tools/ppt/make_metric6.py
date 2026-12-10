"""彻底消除 spAutoFit 干扰：固定框高、anchor=top、单行，测基线。

同时导出 XML 的 off/ext 与 PDF 的基线，用固定框高保证 top 不变。
"""
import os
import win32com.client as win32

OUT = os.path.abspath(os.path.dirname(__file__))
PPT = win32.gencache.EnsureDispatch('PowerPoint.Application')

SIZES = [10, 12, 13, 14, 16, 18, 22, 24, 28, 30, 36, 44]
FONTS = ['微软雅黑', '宋体', '等线']

pres = PPT.Presentations.Add()
pres.PageSetup.SlideWidth = 960
pres.PageSetup.SlideHeight = 540

for font in FONTS:
    s = pres.Slides.Add(pres.Slides.Count + 1, 12)
    y = 10
    for size in SIZES:
        sh = s.Shapes.AddTextbox(1, 60, y, 700, 60)
        tf = sh.TextFrame
        tf.WordWrap = False
        tf.AutoSize = 0          # ppAutoSizeNone：不收缩，框高固定
        tf.TextRange.Text = '%s%d' % (font[:2], size)
        tf.TextRange.Font.Size = size
        tf.TextRange.Font.Name = font
        tf.TextRange.Font.NameFarEast = font
        tf.TextRange.ParagraphFormat.SpaceBefore = 0
        tf.TextRange.ParagraphFormat.SpaceAfter = 0
        tf.TextRange.ParagraphFormat.Alignment = 1
        y += 62

pres.SaveAs(os.path.join(OUT, 'metric6.pptx'))
pres.SaveAs(os.path.join(OUT, 'metric6.pdf'), 32)
pres.Close()
PPT.Quit()
print('ok')
