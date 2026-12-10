import os, sys, json
import win32com.client as win32

src = os.path.abspath(sys.argv[1])
out_pdf = os.path.abspath(sys.argv[2])
out_json = os.path.abspath(sys.argv[3]) if len(sys.argv) > 3 else None

word = win32.gencache.EnsureDispatch('Word.Application')
word.Visible = False
word.DisplayAlerts = 0
doc = word.Documents.Open(src, ReadOnly=True, AddToRecentFiles=False)

info = {}
info['pages'] = doc.ComputeStatistics(2)
info['chars'] = doc.ComputeStatistics(3)
info['lines'] = doc.ComputeStatistics(1)

ps = doc.PageSetup
info['page'] = dict(w=ps.PageWidth, h=ps.PageHeight,
                    top=ps.TopMargin, bottom=ps.BottomMargin,
                    left=ps.LeftMargin, right=ps.RightMargin)
info['content'] = doc.Content.Text

paras = []
for i, p in enumerate(doc.Paragraphs):
    if i > 40:
        break
    rng = p.Range
    pf = p.Format
    pfld = p.Range
    try:
        x = rng.Information(5)
        y = rng.Information(6)
        pg = rng.Information(3)
    except Exception:
        x = y = pg = None
    paras.append(dict(i=i, text=rng.Text[:40],
                      firstLineIndent=pf.FirstLineIndent,
                      leftIndent=pf.LeftIndent,
                      lineSpacing=pf.LineSpacing,
                      lineSpacingRule=pf.LineSpacingRule,
                      spaceBefore=pf.SpaceBefore,
                      spaceAfter=pf.SpaceAfter,
                      align=pf.Alignment,
                      size=rng.Font.Size,
                      name=rng.Font.Name,
                      eastAsia=rng.Font.NameFarEast,
                      page=pg, x=x, y=y))
info['paras'] = paras
doc.SaveAs(out_pdf, FileFormat=17)
doc.Close(False)
word.Quit()

if out_json:
    with open(out_json, 'w', encoding='utf-8') as f:
        json.dump(info, f, ensure_ascii=False, indent=1)
print(json.dumps({k: v for k, v in info.items() if k != 'paras'}, ensure_ascii=False, indent=1)[:1500])
for p in info['paras'][:14]:
    print(p)
