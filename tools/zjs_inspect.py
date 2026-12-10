"""粗解 ZJS 位流，检查块结构与 JBIG BIH 尺寸。"""
import struct
import sys

NAMES = {0: "START_DOC", 1: "END_DOC", 2: "START_PAGE", 3: "END_PAGE",
         4: "JBIG_BIH", 5: "JBIG_BID", 6: "END_JBIG", 9: "START_PLANE",
         10: "END_PLANE"}


def main(path):
    data = open(path, "rb").read()
    i = data.find(b"JZJZ")
    print("file", len(data), "bytes, magic at", i)
    if i < 0:
        print("no JZJZ magic; head:", data[:32])
        return
    i += 4
    pages = 0
    bid_bytes = 0
    while i + 16 <= len(data):
        size, ctype, items, rsvd, sig = struct.unpack(">IIIHH", data[i:i + 16])
        if sig != 0x5A5A:
            print("bad signature at", i, hex(sig))
            break
        name = NAMES.get(ctype, "type%d" % ctype)
        payload = data[i + 16:i + size]
        extra = ""
        if ctype == 4 and len(payload) >= 12:
            xd = struct.unpack(">I", payload[4:8])[0]
            yd = struct.unpack(">I", payload[8:12])[0]
            extra = " XD=%d YD=%d" % (xd, yd)
        if ctype == 5:
            bid_bytes += len(payload)
        if ctype == 2:
            pages += 1
        print("  %-12s size=%-6d items=%-3d rsvd=0x%02x%s"
              % (name, size, items, rsvd, extra))
        i += size
    print("pages:", pages, "jbig data bytes:", bid_bytes, "consumed:", i, "/", len(data))


if __name__ == "__main__":
    main(sys.argv[1])
