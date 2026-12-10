import sys

def esc(s):
    return s.replace("\\", r"\\").replace("(", r"\(").replace(")", r"\)")

def make(path):
    pages = []
    for i in range(3):
        lines = []
        lines.append("BT /F2 26 Tf 72 760 Td (PhonePrint PDF Test) Tj ET")
        lines.append("BT /F1 12 Tf 72 720 Td (Page %d of 3 - rendered by PdfRenderer) Tj ET" % (i + 1))
        y = 680
        for n in range(14):
            lines.append("BT /F1 10 Tf 72 %d Td (Line %02d: The quick brown fox jumps over the lazy dog 0123456789.) Tj ET" % (y, n + 1))
            y -= 18
        lines.append("0.8 0.3 0.2 RG 2 w 60 120 475 500 re S")
        lines.append("BT /F1 9 Tf 72 100 Td (footer page %d) Tj ET" % (i + 1))
        pages.append("\n".join(lines))

    objs = {}
    objs[1] = "<< /Type /Catalog /Pages 2 0 R >>"
    kids = " ".join("%d 0 R" % (5 + 2 * i) for i in range(len(pages)))
    objs[2] = "<< /Type /Pages /Kids [%s] /Count %d >>" % (kids, len(pages))
    objs[3] = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"
    objs[4] = "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>"
    for i, content in enumerate(pages):
        page_obj = 5 + 2 * i
        content_obj = 6 + 2 * i
        objs[page_obj] = ("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
                          "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents %d 0 R >>" % content_obj)
        data = content.encode("latin-1")
        objs[content_obj] = ("<< /Length %d >>\nstream\n" % len(data)) + content + "\nendstream"

    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = {}
    for num in range(1, max(objs) + 1):
        offsets[num] = len(out)
        out += ("%d 0 obj\n" % num).encode("latin-1")
        out += objs[num].encode("latin-1")
        out += b"\nendobj\n"
    xref_pos = len(out)
    size = max(objs) + 1
    out += ("xref\n0 %d\n" % size).encode("latin-1")
    out += b"0000000000 65535 f \n"
    for num in range(1, size):
        out += ("%010d 00000 n \n" % offsets[num]).encode("latin-1")
    out += ("trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (size, xref_pos)).encode("latin-1")
    open(path, "wb").write(out)
    print("wrote", path, len(out), "bytes")

make(sys.argv[1])
