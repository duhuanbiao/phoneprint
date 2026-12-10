"""P4 PBM -> PNG（缩小便于查看），无第三方依赖。"""
import sys, zlib, struct

def read_pbm(path):
    d = open(path, "rb").read()
    assert d[:2] == b"P4", d[:2]
    i = 2
    nums = []
    while len(nums) < 2:
        while i < len(d) and d[i:i+1].isspace():
            i += 1
        if d[i:i+1] == b"#":
            while i < len(d) and d[i] != 10:
                i += 1
            continue
        j = i
        while j < len(d) and d[j:j+1].isdigit():
            j += 1
        nums.append(int(d[i:j]))
        i = j
    i += 1
    w, h = nums
    bpl = (w + 7) // 8
    return w, h, d[i:i + bpl * h], bpl

def to_png(src, dst, max_w=900):
    w, h, data, bpl = read_pbm(src)
    step = max(1, (w + max_w - 1) // max_w)
    ow, oh = w // step, h // step
    rows = []
    for y in range(0, h, step):
        row = bytearray([0])
        base = y * bpl
        for x in range(0, w, step):
            bit = (data[base + (x >> 3)] >> (7 - (x & 7))) & 1
            v = 0 if bit else 255
            row += bytes((v, v, v))
        rows.append(bytes(row))
    raw = b"".join(rows)

    def chunk(tag, payload):
        c = struct.pack(">I", len(payload)) + tag + payload
        return c + struct.pack(">I", zlib.crc32(tag + payload) & 0xffffffff)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", ow, oh, 8, 2, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 6))
    png += chunk(b"IEND", b"")
    open(dst, "wb").write(png)
    print("wrote", dst, ow, "x", oh)

to_png(sys.argv[1], sys.argv[2])
