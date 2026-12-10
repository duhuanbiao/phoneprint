"""生成一张 1bit PBM（P4）测试图，用来验证 XQX 编解码往返。"""
import sys, zlib

w, h = 1600, 2200
row_bytes = (w + 7) // 8
buf = bytearray(row_bytes * h)


def px(x, y, on=True):
    if 0 <= x < w and 0 <= y < h and on:
        buf[y * row_bytes + (x >> 3)] |= 0x80 >> (x & 7)


def hline(x0, x1, y, t=3):
    for yy in range(y, y + t):
        for x in range(x0, x1):
            px(x, yy)


def vline(x, y0, y1, t=3):
    for xx in range(x, x + t):
        for y in range(y0, y1):
            px(xx, y)


def rect(x0, y0, x1, y1, t=3):
    hline(x0, x1, y0, t)
    hline(x0, x1, y1 - t, t)
    vline(x0, y0, y1, t)
    vline(x1 - t, y0, y1, t)


# 外框
rect(80, 100, w - 80, h - 100, 5)
# 标题条
for y in range(160, 260):
    for x in range(120, w - 120):
        if (x // 8 + y // 8) % 2 == 0:
            px(x, y)
# 正文横线
y = 340
while y < 1400:
    hline(160, w - 160, y, 3)
    y += 46
# 一个实心块 + 一个棋盘块
for yy in range(1500, 1750):
    for xx in range(200, 700):
        px(xx, yy)
for yy in range(1500, 1750):
    for xx in range(800, 1300):
        if ((xx // 6) + (yy // 6)) % 2 == 0:
            px(xx, yy)
# 底部斜线
for i in range(1800, 2100):
    for t in range(4):
        px(i - 1700 + 200, i + t)

with open(sys.argv[1], "wb") as f:
    f.write(b"P4\n%d %d\n" % (w, h))
    f.write(bytes(buf))
print("wrote", sys.argv[1], w, "x", h, (len(buf) + 20), "bytes")
