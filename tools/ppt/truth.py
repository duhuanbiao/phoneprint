"""从 PowerPoint 导出的 PDF 里提取逐行文本 + bbox + 字号，作为版式对拍基准。"""
import json
import sys

import pymupdf


def lines_of(pdf):
    doc = pymupdf.open(pdf)
    out = []
    for pno, page in enumerate(doc):
        d = page.get_text('dict')
        for block in d['blocks']:
            if block['type'] != 0:
                continue
            for line in block['lines']:
                txt = ''
                sizes = []
                for span in line['spans']:
                    txt += span['text']
                    sizes.append(round(span['size'], 2))
                if not txt.strip():
                    continue
                bb = line['bbox']
                out.append(dict(
                    page=pno, text=txt,
                    x0=round(bb[0], 2), y0=round(bb[1], 2),
                    x1=round(bb[2], 2), y1=round(bb[3], 2),
                    size=sizes[0] if sizes else 0,
                ))
    return out


def report(pdf, name):
    ls = lines_of(pdf)
    print('=== %s  (%d lines)' % (name, len(ls)))
    prev = None
    for l in ls:
        gap = '' if prev is None or prev['page'] != l['page'] else \
            ' dy=%.2f' % (l['y0'] - prev['y0'])
        print('  p%d %-7.2f x0=%-7.2f x1=%-7.2f y0=%-7.2f y1=%-7.2f sz=%-5.1f %s%s'
              % (l['page'], l['size'], l['x0'], l['x1'], l['y0'], l['y1'],
                 l['size'], l['text'][:34], gap))
        prev = l
    return ls


if __name__ == '__main__':
    all_ = {}
    for n in ['title', 'bullets', 'table', 'shapes', 'picture', 'mixed', 'four3']:
        all_[n] = report(n + '.pdf', n)
    with open('truth_ppt.json', 'w', encoding='utf-8') as f:
        json.dump(all_, f, ensure_ascii=False, indent=1)
