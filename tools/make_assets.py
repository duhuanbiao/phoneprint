import struct, zipfile, os, sys

out = sys.argv[1]
os.makedirs(out, exist_ok=True)

# ---------- BMP ----------
w, h = 800, 600
row = (w * 3 + 3) // 4 * 4
pixels = bytearray()
for y in range(h - 1, -1, -1):
    line = bytearray()
    for x in range(w):
        r = int(200 * x / w) + 30
        g = int(120 * y / h) + 40
        b = 180 - int(120 * x / w)
        # 画一个白色方框和一些斜线，方便看出缩放/方向
        if 80 < x < 720 and 100 < y < 500:
            if x < 92 or x > 708 or y < 112 or y > 488:
                r, g, b = 255, 255, 255
        if abs((x - 400) - (y - 300) * 2) < 6:
            r, g, b = 255, 255, 255
        line += bytes((max(0, min(255, b)), max(0, min(255, g)), max(0, min(255, r))))
    line += b"\x00" * (row - len(line))
    pixels += line

header = b"BM" + struct.pack("<IHHI", 54 + len(pixels), 0, 0, 54)
dib = struct.pack("<IiiHHIIiiII", 40, w, h, 1, 24, 0, len(pixels), 2835, 2835, 0, 0)
open(os.path.join(out, "test.bmp"), "wb").write(header + dib + bytes(pixels))

# ---------- DOCX ----------
doc = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:body>
<w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>PhonePrint 文档测试</w:t></w:r></w:p>
<w:p><w:r><w:t>这是一段正文，用来验证 Word 解析、自动换行与分页是否正常。中英文混排 Mixed Content 0123456789。</w:t></w:r></w:p>
<w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>二级标题</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>列表项一</w:t></w:r></w:p>
<w:p><w:pPr><w:numPr><w:ilvl w:val="0"/></w:numPr></w:pPr><w:r><w:t>列表项二</w:t></w:r></w:p>
<w:tbl>
<w:tr><w:tc><w:p><w:r><w:t>姓名</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>数量</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>备注</w:t></w:r></w:p></w:tc></w:tr>
<w:tr><w:tc><w:p><w:r><w:t>张三</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>12</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>已发货</w:t></w:r></w:p></w:tc></w:tr>
<w:tr><w:tc><w:p><w:r><w:t>李四</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>8</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>待确认</w:t></w:r></w:p></w:tc></w:tr>
</w:tbl>
<w:p><w:r><w:t>结尾段落，用于确认分页之后的排版仍然正确。</w:t></w:r></w:p>
<w:sectPr/>
</w:body></w:document>"""

content_types = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

with zipfile.ZipFile(os.path.join(out, "test.docx"), "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("[Content_Types].xml", content_types)
    z.writestr("_rels/.rels", rels)
    z.writestr("word/document.xml", doc)

# ---------- HTML ----------
html = """<!doctype html><html><head><meta charset="utf-8">
<style>
body{font-family:sans-serif;margin:0;padding:0;color:#1a1a1a}
.hero{background:#C0503A;color:#fff;padding:48px 40px}
.hero h1{margin:0;font-size:42px;letter-spacing:-1px}
.hero p{margin:10px 0 0;opacity:.85}
.wrap{padding:32px 40px}
h2{font-size:20px;margin:28px 0 10px;border-bottom:1px solid #e6e0d3;padding-bottom:6px}
table{border-collapse:collapse;width:100%;margin-top:12px;font-size:14px}
th,td{border:1px solid #ddd6c8;padding:8px 10px;text-align:left}
th{background:#f4f0e8}
.note{background:#f7f1e8;border-left:4px solid #C0503A;padding:12px 16px;margin-top:24px;font-size:13px}
</style></head><body>
<div class="hero"><h1>PhonePrint 网页打印</h1><p>WebView 离屏渲染 → PDF → IPP</p></div>
<div class="wrap">
<h2>为什么单独做一条路径</h2>
<p>网页的排版由浏览器决定，直接重排文字会丢失样式。这里把整页按 A4 比例渲染，再逐页切片，保证版式与网页一致。</p>
<h2>测试表格</h2>
<table><tr><th>项目</th><th>数值</th><th>说明</th></tr>
<tr><td>页面宽度</td><td>794 CSS px</td><td>对应 A4 96dpi</td></tr>
<tr><td>渲染宽度</td><td>1240 px</td><td>约 150dpi</td></tr>
<tr><td>分页</td><td>自动</td><td>按 A4 高度切片</td></tr></table>
<h2>长段落</h2>
<p>这一段用来把内容撑到第二页，验证切片与页码逻辑。The quick brown fox jumps over the lazy dog. 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789.</p>
<p>Another paragraph to make sure the second page is not empty and the page break lands in a sensible place. 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789 0123456789.</p>
<div class="note">如果这一页能完整打印出来，说明 HTML → PDF 通道工作正常。</div>
</div></body></html>"""
open(os.path.join(out, "test.html"), "w", encoding="utf-8").write(html)

for name in ("test.bmp", "test.docx", "test.html"):
    p = os.path.join(out, name)
    print(name, os.path.getsize(p), "bytes")
