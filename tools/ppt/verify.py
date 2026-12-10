"""真机渲染验证：调用 DevRenderActivity 生成 PDF，再与 PowerPoint 基准逐行对比。

不依赖 adb input（MIUI 拒绝注入事件），也不依赖外部存储权限：
样本打在 debug APK 的 assets 里，输出落到应用自己的外部目录。
"""
import os
import re
import subprocess
import sys

import pymupdf

HERE = os.path.abspath(os.path.dirname(__file__))
ADB = r'D:\android\platform-tools\adb.exe'
SERIAL = 'c30d57f8'
PKG = 'com.phoneprint.app'
EXT = '/storage/emulated/0/Android/data/com.phoneprint.app/files'


def adb(*args, timeout=120):
    return subprocess.run([ADB, '-s', SERIAL] + list(args), capture_output=True,
                          text=True, encoding='utf-8', errors='replace', timeout=timeout)


def render(name, paper='a4', orient='l', scale='fit'):
    adb('shell', 'am', 'force-stop', PKG)
    import time
    time.sleep(0.6)
    adb('logcat', '-c')
    adb('shell', 'rm', '-f', f'{EXT}/{name}.pdf')
    # -f 0x10000000（NEW_TASK）：否则前台已有实例时 am start 只会复用它，
    # 新传的 -e 参数被丢弃，输出文件还是上一份（排查时踩过）。
    adb('shell', 'am', 'start', '-f', '0x10000000',
        '-n', f'{PKG}/.DevRenderActivity',
        '-e', 'pptx', f'asset:ppt/{name}.pptx',
        '-e', 'out', f'{name}.pdf',
        '-e', 'paper', paper, '-e', 'orient', orient, '-e', 'scale', scale)
    local = os.path.join(HERE, f'app_{name}.pdf')
    if os.path.exists(local):
        os.remove(local)
    # 等 logcat 出现结果
    for _ in range(50):
        out = adb('logcat', '-d', '-s', 'DevRender').stdout or ''
        lines = [l for l in out.splitlines() if 'DevRender:' in l]
        if lines:
            last = lines[-1].split('DevRender:')[-1].strip()
            if last.startswith('OK') or last.startswith('FAIL'):
                adb('pull', f'{EXT}/{name}.pdf', local)
                return last, (local if os.path.exists(local) else None)
        time.sleep(0.4)
    return 'TIMEOUT', None


def lines(page):
    out = []
    for blk in page.get_text('dict')['blocks']:
        if blk['type'] != 0:
            continue
        for ln in blk['lines']:
            # 按 span 拆开：PyMuPDF 会把位置很接近的「• 正文」合成一行，
            # 而 PowerPoint 的 PDF 里它们是两个独立的绘制项。
            for s in ln['spans']:
                t = s['text']
                if not t.strip():
                    continue
                out.append((t, s['origin'][0], s['origin'][1], s['size']))
    return out


def norm(s):
    return re.sub(r'\s+', '', s)


def compare(name, local):
    truth = os.path.join(HERE, name + '.pdf')
    if not os.path.exists(truth) or not local:
        print('  missing pdf')
        return 1
    a, b = pymupdf.open(truth), pymupdf.open(local)
    pa, pb = a[0], b[0]
    # 「适合纸张」= 等比缩放到纸内并居中；用几何算，避免从内容反推
    sc = min(pb.rect.width / pa.rect.width, pb.rect.height / pa.rect.height)
    ox = (pb.rect.width - pa.rect.width * sc) / 2
    oy = (pb.rect.height - pa.rect.height * sc) / 2
    la, lb = lines(pa), lines(pb)
    print('  %s → %s  scale=%.4f origin=(%.2f,%.2f)  lines %d vs %d'
          % (pa.rect, pb.rect, sc, ox, oy, len(la), len(lb)))
    used = [False] * len(lb)
    bad, worst = 0, 0.0
    for (t, x, y, sz) in la:
        best, bd = -1, 1e9
        for i, (t2, x2, y2, sz2) in enumerate(lb):
            if used[i] or norm(t2) != norm(t):
                continue
            d = abs((x2 - ox) / sc - x) + abs((y2 - oy) / sc - y)
            if d < bd:
                bd, best = d, i
        if best < 0:
            print('   MISS  %-30s (%.1f,%.1f)' % (t[:30], x, y))
            bad += 1
            continue
        used[best] = True
        t2, x2, y2, sz2 = lb[best]
        dx = (x2 - ox) / sc - x
        dy = (y2 - oy) / sc - y
        ds = sz2 / sc - sz
        worst = max(worst, abs(dx), abs(dy))
        st = 'OK' if abs(dx) < 1.2 and abs(dy) < 1.2 else ('~' if abs(dx) < 3 else '!!')
        if st != 'OK':
            bad += 1
            print('   %-2s dx=%+6.2f dy=%+6.2f dsz=%+.2f  %s' % (st, dx, dy, ds, t[:28]))
    for i, (t2, x2, y2, sz2) in enumerate(lb):
        if not used[i]:
            print('   EXTRA %-28s (%.1f,%.1f)' % (t2[:28], x2, y2))
            bad += 1
    print('  → 偏差 %d/%d，最大位移 %.2fpt' % (bad, len(la), worst))
    return bad


if __name__ == '__main__':
    names = sys.argv[1:] or ['title', 'bullets', 'table', 'shapes', 'picture', 'mixed', 'four3']
    total = 0
    for n in names:
        print('===', n)
        msg, local = render(n)
        print('  ', msg)
        total += compare(n, local)
        print()
    print('合计偏差行:', total)
