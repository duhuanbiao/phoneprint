"""生成三份模拟真实场景的 docx，用于验收 DOCX 渲染器。"""
import os
import struct
import sys
import zipfile
import zlib

OUT = sys.argv[1] if len(sys.argv) > 1 else "."

W = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
R = 'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"'
WP = 'xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"'
A = 'xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"'
PIC = 'xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"'

CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Default Extension="png" ContentType="image/png"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
<Override PartName="/word/numbering.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml"/>
<Override PartName="/word/header1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"/>
<Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/>
</Types>"""

RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

DOC_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image1.png"/>
<Relationship Id="rId6" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/header" Target="header1.xml"/>
<Relationship Id="rId7" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer" Target="footer1.xml"/>
</Relationships>"""

STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles %s>
<w:docDefaults>
  <w:rPrDefault><w:rPr><w:rFonts w:ascii="Times New Roman" w:eastAsia="宋体"/><w:sz w:val="21"/></w:rPr></w:rPrDefault>
  <w:pPrDefault><w:pPr><w:spacing w:after="0" w:line="240" w:lineRule="auto"/></w:pPr></w:pPrDefault>
</w:docDefaults>
<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/>
  <w:pPr><w:jc w:val="center"/><w:spacing w:before="240" w:after="360" w:line="360" w:lineRule="auto"/></w:pPr>
  <w:rPr><w:b/><w:rFonts w:eastAsia="黑体"/><w:sz w:val="44"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/>
  <w:pPr><w:spacing w:before="200" w:after="120" w:line="300" w:lineRule="auto"/></w:pPr>
  <w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Body"><w:name w:val="Body Text"/><w:basedOn w:val="Normal"/>
  <w:pPr><w:ind w:firstLine="480"/><w:spacing w:line="360" w:lineRule="auto" w:after="60"/></w:pPr>
  <w:rPr><w:sz w:val="24"/></w:rPr></w:style>
<w:style w:type="paragraph" w:styleId="Right"><w:name w:val="Right"/><w:basedOn w:val="Normal"/>
  <w:pPr><w:jc w:val="right"/><w:spacing w:before="240" w:line="300" w:lineRule="auto"/></w:pPr></w:style>
</w:styles>""" % W

NUMBERING = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:numbering %s>
<w:abstractNum w:abstractNumId="0">
  <w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%%1."/><w:ind w:left="720" w:hanging="360"/></w:lvl>
  <w:lvl w:ilvl="1"><w:start w:val="1"/><w:numFmt w:val="lowerLetter"/><w:lvlText w:val="%%2)"/><w:ind w:left="1440" w:hanging="360"/></w:lvl>
  <w:lvl w:ilvl="2"><w:start w:val="1"/><w:numFmt w:val="bullet"/><w:lvlText w:val="•"/><w:ind w:left="2160" w:hanging="360"/></w:lvl>
</w:abstractNum>
<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>
</w:numbering>""" % W

HEADER = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:hdr %s><w:p><w:pPr><w:jc w:val="right"/></w:pPr><w:r><w:rPr><w:sz w:val="28"/></w:rPr>
<w:t>设备采购合同 · 内部资料</w:t></w:r></w:p></w:hdr>""" % W

FOOTER = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:ftr %s><w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t>第 </w:t></w:r>
<w:fldSimple w:instr=" PAGE "><w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t>1</w:t></w:r></w:fldSimple>
<w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t> 页 / 共 </w:t></w:r>
<w:fldSimple w:instr=" NUMPAGES "><w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t>1</w:t></w:r></w:fldSimple>
<w:r><w:rPr><w:sz w:val="24"/></w:rPr><w:t> 页</w:t></w:r></w:p></w:ftr>""" % W

SECT = """<w:sectPr><w:headerReference w:type="default" r:id="rId6"/><w:footerReference w:type="default" r:id="rId7"/><w:pgSz w:w="11906" w:h="16838"/>
<w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="851" w:footer="992"/>
</w:sectPr>"""


def para(text, style=None, align=None, bold=False, size=None, page_break=False):
    props = ""
    if style or align or page_break:
        props = "<w:pPr>"
        if style:
            props += '<w:pStyle w:val="%s"/>' % style
        if align:
            props += '<w:jc w:val="%s"/>' % align
        if page_break:
            props += "<w:pageBreakBefore/>"
        props += "</w:pPr>"
    rpr = ""
    if bold or size:
        rpr = "<w:rPr>"
        if bold:
            rpr += "<w:b/>"
        if size:
            rpr += '<w:sz w:val="%d"/>' % size
        rpr += "</w:rPr>"
    return '<w:p>%s<w:r>%s<w:t xml:space="preserve">%s</w:t></w:r></w:p>' % (props, rpr, text)


def runs_para(runs, style=None, align=None):
    props = ""
    if style or align:
        props = "<w:pPr>"
        if style:
            props += '<w:pStyle w:val="%s"/>' % style
        if align:
            props += '<w:jc w:val="%s"/>' % align
        props += "</w:pPr>"
    body = ""
    for text, style_name in runs:
        rpr = ""
        if style_name == "b":
            rpr = "<w:rPr><w:b/></w:rPr>"
        elif style_name == "i":
            rpr = "<w:rPr><w:i/></w:rPr>"
        elif style_name == "u":
            rpr = "<w:rPr><w:u w:val=\"single\"/></w:rPr>"
        elif style_name == "red":
            rpr = '<w:rPr><w:color w:val="C00000"/><w:b/></w:rPr>'
        elif style_name == "small":
            rpr = '<w:rPr><w:sz w:val="24"/></w:rPr>'
        body += '<w:r>%s<w:t xml:space="preserve">%s</w:t></w:r>' % (rpr, text)
    return '<w:p>%s%s</w:p>' % (props, body)


def numbered(text, level):
    return ('<w:p><w:pPr><w:numPr><w:ilvl w:val="%d"/><w:numId w:val="1"/></w:numPr>'
            '<w:spacing w:line="300" w:lineRule="auto" w:after="60"/></w:pPr>'
            '<w:r><w:t xml:space="preserve">%s</w:t></w:r></w:p>' % (level, text))


def table():
    def cell(text, span=0, merge=0):
        props = ""
        if span or merge:
            props = "<w:tcPr>"
            if span:
                props += '<w:gridSpan w:val="%d"/>' % span
            if merge == 1:
                props += '<w:vMerge w:val="restart"/>'
            elif merge == 2:
                props += "<w:vMerge/>"
            props += "</w:tcPr>"
        body = "" if merge == 2 else ('<w:p><w:r><w:t>%s</w:t></w:r></w:p>' % text)
        return "<w:tc>%s%s</w:tc>" % (props, body)

    rows = []
    rows.append("<w:tr>" + cell("项目名称", span=2) + cell("金额（元）") + "</w:tr>")
    rows.append("<w:tr>" + cell("A 类耗材", merge=1) + cell("硒鼓 CC388A") + cell("1,280.00") + "</w:tr>")
    rows.append("<w:tr>" + cell("", merge=2) + cell("墨粉补充装") + cell("360.00") + "</w:tr>")
    rows.append("<w:tr>" + cell("B 类耗材") + cell("打印纸 A4 70g") + cell("2,140.00") + "</w:tr>")
    rows.append("<w:tr>" + cell("合计", span=2) + cell("3,780.00") + "</w:tr>")
    return ('<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/><w:tblBorders><w:top w:val="single" w:sz="8" w:color="000000"/><w:left w:val="single" w:sz="8" w:color="000000"/><w:bottom w:val="single" w:sz="8" w:color="000000"/><w:right w:val="single" w:sz="8" w:color="000000"/><w:insideH w:val="dashed" w:sz="4" w:color="808080"/><w:insideV w:val="double" w:sz="6" w:color="000000"/></w:tblBorders></w:tblPr>'
            '<w:tblGrid><w:gridCol w:w="2600"/><w:gridCol w:w="3200"/><w:gridCol w:w="2400"/></w:tblGrid>'
            + "".join(rows) + "</w:tbl>")


def image_para():
    return ('<w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:drawing>'
            '<wp:inline distT="0" distB="0" distL="0" distR="0">'
            '<wp:extent cx="3429000" cy="2057400"/><wp:docPr id="1" name="Picture 1"/>'
            '<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">'
            '<pic:pic><pic:nvPicPr><pic:cNvPr id="1" name="image1.png"/><pic:cNvPicPr/></pic:nvPicPr>'
            '<pic:blipFill><a:blip r:embed="rId5"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>'
            '<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="3429000" cy="2057400"/></a:xfrm>'
            '<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>'
            '</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>')


def png(width, height):
    rows = []
    for y in range(height):
        row = bytearray([0])
        for x in range(width):
            if 40 < x < width - 40 and 40 < y < height - 40:
                if (x - 40) % 60 < 30:
                    row += bytes((200, 80, 60))
                else:
                    row += bytes((245, 240, 230))
            else:
                row += bytes((40, 40, 40))
        rows.append(bytes(row))
    raw = b"".join(rows)

    def chunk(tag, payload):
        return (struct.pack(">I", len(payload)) + tag + payload
                + struct.pack(">I", zlib.crc32(tag + payload) & 0xffffffff))

    data = b"\x89PNG\r\n\x1a\n"
    data += chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
    data += chunk(b"IDAT", zlib.compress(raw, 6))
    data += chunk(b"IEND", b"")
    return data


def write(name, body, with_image=False, with_numbering=False):
    path = os.path.join(OUT, name)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", CONTENT_TYPES)
        z.writestr("_rels/.rels", RELS)
        z.writestr("word/styles.xml", STYLES)
        if with_numbering:
            z.writestr("word/numbering.xml", NUMBERING)
        z.writestr("word/header1.xml", HEADER)
        z.writestr("word/footer1.xml", FOOTER)
        if True:
            z.writestr("word/_rels/document.xml.rels", DOC_RELS)
            z.writestr("word/media/image1.png", png(480, 288))
        xml = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
               '<w:document %s %s %s %s %s><w:body>%s%s</w:body></w:document>'
               % (W, R, WP, A, PIC, body, SECT))
        z.writestr("word/document.xml", xml)
    print("wrote", path, os.path.getsize(path), "bytes")


# 1. 合同/公文
contract = []
contract.append(para("设备采购合同", style="Heading1"))
contract.append(runs_para([
    ("合同编号：", "b"), ("PP-2026-1208", ""), ("        签订地点：", "b"), ("杭州", ""),
], style="Body"))
contract.append(para("第一条 标的与数量", style="Heading2"))
contract.append(para("甲方向乙方采购打印机耗材一批，具体型号、数量与单价以附件清单为准。乙方应保证所供货物为原厂正品，"
                     "并提供不少于十二个月的质量保证。", style="Body"))
contract.append(runs_para([
    ("特别约定：", "red"),
    ("若单批次到货合格率低于 98%，乙方应在 ", ""),
    ("三个工作日", "b"),
    ("内完成换货，并承担由此产生的全部运费。", ""),
], style="Body"))
contract.append(para("第二条 交付与验收", style="Heading2"))
contract.append(para("乙方应于合同生效之日起十五个工作日内将货物送达甲方指定地点。甲方应在收货后五个工作日内完成验收，"
                     "逾期未提出异议视为验收合格。", style="Body"))
contract.append(para("第三条 付款方式", style="Heading2"))
contract.append(para("验收合格后三十日内，甲方以银行转账方式支付合同总价的 95%，余款作为质保金于质保期满后支付。", style="Body"))
contract.append(para("甲方：____________________          乙方：____________________", style="Right"))
contract.append(para("日期：2026 年 12 月 8 日", style="Right"))
contract.append(para("附件一：耗材清单", style="Heading2", page_break=True))
contract.append(para("本页用于验证分页符是否正确生效（应另起一页）。", style="Body"))
contract.append(table())
write("contract.docx", "".join(contract))

# 2. 表格 + 图片
doc2 = []
doc2.append(para("耗材采购明细", style="Heading1"))
doc2.append(para("下表用于验证表格边框、横向合并（项目名称占两列）与纵向合并（A 类耗材跨两行）。", style="Body"))
doc2.append(table())
doc2.append("<w:p/>")
doc2.append(para("下图用于验证内联图片：按 Word 中指定的 270×162 磅尺寸居中放置。", style="Body"))
doc2.append(image_para())
doc2.append(runs_para([
    ("图片说明：", "b"),
    ("以上色块由程序生成，用于检查缩放与位置；", ""),
    ("不应出现拉伸或裁切", "u"), ("。", ""),
], style="Body"))
write("table_image.docx", "".join(doc2), with_image=True)

# 3. 多级编号
doc3 = []
doc3.append(para("打印故障排查步骤", style="Heading1"))
doc3.append(para("按顺序核对下列项目，可解决大部分无法打印的问题。", style="Body"))
doc3.append(numbered("检查网络连通性", 0))
doc3.append(numbered("确认手机与打印机在同一网段", 1))
doc3.append(numbered("用 ping 测试打印机 IP", 1))
doc3.append(numbered("确认协议与端口", 0))
doc3.append(numbered("IPP 使用 631，RAW 使用 9100", 1))
doc3.append(numbered("路由器上 p910nd 是否监听 9100", 2))
doc3.append(numbered("重启打印服务", 0))
doc3.append(numbered("必要时重启路由器与打印机", 1))
doc3.append(runs_para([
    ("提示：", "b"), ("修改配置后请重新点击", ""), ("连接并保存", "i"), ("。", ""),
], style="Body"))
write("list.docx", "".join(doc3), with_numbering=True)


# 4. 长表格（跨页 + 表头重复）
def long_table():
    def row(cells, header=False):
        props = "<w:trPr><w:tblHeader/></w:trPr>" if header else ""
        tds = "".join('<w:tc><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:tc>' % c for c in cells)
        return "<w:tr>%s%s</w:tr>" % (props, tds)

    body = [row(["序号", "物品名称", "规格型号", "数量", "单价", "金额"], header=True)]
    for i in range(1, 46):
        body.append(row([str(i), "打印耗材 %d" % i, "CC388A-%03d" % i, str(i % 9 + 1),
                         "%.2f" % (i * 3.5), "%.2f" % (i * i * 1.5)]))
    return ('<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/><w:tblBorders><w:top w:val="single" w:sz="8" w:color="000000"/><w:left w:val="single" w:sz="8" w:color="000000"/><w:bottom w:val="single" w:sz="8" w:color="000000"/><w:right w:val="single" w:sz="8" w:color="000000"/><w:insideH w:val="dashed" w:sz="4" w:color="808080"/><w:insideV w:val="double" w:sz="6" w:color="000000"/></w:tblBorders></w:tblPr>'
            '<w:tblGrid><w:gridCol w:w="900"/><w:gridCol w:w="2600"/><w:gridCol w:w="2200"/>'
            '<w:gridCol w:w="900"/><w:gridCol w:w="1200"/><w:gridCol w:w="1400"/></w:tblGrid>'
            + "".join(body) + "</w:tbl>")


doc4 = []
doc4.append(para("耗材明细表（长表分页测试）", style="Heading1"))
doc4.append(para("下表共 46 行，表头标记了 tblHeader，跨页时应自动重复表头。", style="Body"))
doc4.append(long_table())
doc4.append(para("表格之后的内容应紧接在最后一页。", style="Body"))
write("long_table.docx", "".join(doc4))
