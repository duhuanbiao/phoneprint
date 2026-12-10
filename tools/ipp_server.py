"""极简 IPP 打印机模拟器，用于验证 PhonePrint 的 IPP 客户端。

监听 0.0.0.0:8631，支持 Get-Printer-Attributes 与 Print-Job，
收到的 PDF 保存到 received/ 目录，并在控制台打印关键参数。
"""
import os
import struct
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8631
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "received")
os.makedirs(OUT, exist_ok=True)

# 模拟一台 CUPS 服务器上的队列
QUEUES = [
    ("HP_LaserJet_Professional_M1136_MFP", "HP LaserJet Professional M1136 MFP"),
    ("PDF", "CUPS-PDF virtual printer"),
]


def u16(n):
    return struct.pack(">H", n)


def u32(n):
    return struct.pack(">I", n & 0xFFFFFFFF)


def attr(tag, name, value, lang=False):
    nb = name.encode()
    if lang:
        v = u16(0x0000) + u16(len(value.encode())) + value.encode()
    else:
        v = value if isinstance(value, bytes) else value.encode()
    return bytes([tag]) + u16(len(nb)) + nb + u16(len(v)) + v


def s(tag, name, value):
    return attr(tag, name, value)


def integer(name, value):
    return attr(0x21, name, u32(value))


def enum(name, value):
    return attr(0x23, name, u32(value))


def parse(data):
    if len(data) < 8:
        return None
    op = struct.unpack(">H", data[2:4])[0]
    rid = data[4:8]
    pos = 8
    attrs = []
    last = None
    while pos < len(data):
        tag = data[pos]
        pos += 1
        if tag == 0x03:
            break
        if tag < 0x10:
            continue
        if pos + 2 > len(data):
            break
        nl = struct.unpack(">H", data[pos:pos + 2])[0]
        pos += 2
        name = data[pos:pos + nl].decode("utf-8", "replace")
        pos += nl
        if pos + 2 > len(data):
            break
        vl = struct.unpack(">H", data[pos:pos + 2])[0]
        pos += 2
        val = data[pos:pos + vl]
        pos += vl
        if nl:
            last = name
        attrs.append((last, tag, val))
    return op, rid, attrs, data[pos:]


def printer_attrs(printer_name="PhonePrint Virtual IPP", model="Virtual IPP 1.0"):
    out = b""
    out += s(0x42, "printer-name", printer_name)
    out += s(0x41, "printer-info", "virtual printer for testing")
    out += s(0x41, "printer-location", "lab")
    out += s(0x42, "printer-make-and-model", model)
    out += enum("printer-state", 3)
    out += s(0x44, "printer-state-reasons", "none")
    out += s(0x44, "document-format-supported", "application/pdf")
    out += s(0x44, "document-format-supported", "application/octet-stream")
    out += s(0x44, "document-format-default", "application/pdf")
    out += s(0x44, "media-supported", "iso_a4_210x297mm")
    out += s(0x44, "media-supported", "iso_a5_148x210mm")
    out += s(0x44, "media-supported", "na_letter_8.5x11in")
    out += s(0x44, "media-default", "iso_a4_210x297mm")
    out += s(0x44, "sides-supported", "one-sided")
    out += s(0x44, "sides-supported", "two-sided-long-edge")
    out += s(0x44, "sides-default", "one-sided")
    out += s(0x44, "print-color-mode-supported", "color")
    out += s(0x44, "print-color-mode-supported", "monochrome")
    out += s(0x44, "print-scaling-supported", "auto")
    out += s(0x44, "print-scaling-supported", "fit")
    out += enum("orientation-requested-supported", 3)
    out += enum("orientation-requested-supported", 4)
    out += s(0x44, "ipp-versions-supported", "1.1")
    out += s(0x44, "ipp-versions-supported", "2.0")
    return out


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        parsed = parse(body)
        if not parsed:
            self.send_error(400)
            return
        op, rid, attrs, document = parsed
        path = urlparse(self.path).path or "/"
        queue = path[len("/printers/"):].strip("/") if path.startswith("/printers/") else ""
        host = self.headers.get("Host", "127.0.0.1")

        # CUPS-Get-Printers：模拟 CUPS 的队列列表
        if op == 0x4001 and path == "/":
            resp = b"\x01\x01" + u16(0x0000) + rid + b"\x01"
            resp += s(0x47, "attributes-charset", "utf-8")
            resp += s(0x48, "attributes-natural-language", "zh-cn")
            resp += s(0x41, "status-message", "successful-ok")
            for name, model in QUEUES:
                resp += b"\x04" + printer_attrs(name, model)
                resp += s(0x45, "printer-uri-supported", "ipp://%s/printers/%s" % (host, name))
            resp += b"\x03"
            print("[CUPS] CUPS-Get-Printers -> %d queues" % len(QUEUES))
            self.reply(resp)
            return

        # 其它路径按 CUPS 行为返回 404，用于验证客户端的路径回退
        if path != "/" and not path.startswith("/printers/"):
            print("[CUPS] 404 %s" % path)
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()
            return

        if op == 0x000B:
            name = queue or "PhonePrint Virtual IPP"
            model = dict(QUEUES).get(queue, "Virtual IPP 1.0")
            print("[IPP] Get-Printer-Attributes path=%s" % path)
            resp = b"\x01\x01" + u16(0x0000) + rid + b"\x01"
            resp += s(0x47, "attributes-charset", "utf-8")
            resp += s(0x48, "attributes-natural-language", "zh-cn")
            resp += s(0x41, "status-message", "successful-ok")
            resp += b"\x04" + printer_attrs(name, model) + b"\x03"
            self.reply(resp)
            return

        if op == 0x0002:
            job_name = ""
            media = sides = color = scaling = ""
            for name, tag, val in attrs:
                try:
                    text = val.decode("utf-8")
                except Exception:
                    text = ""
                if name == "job-name":
                    job_name = text
                elif name == "media":
                    media = text
                elif name == "sides":
                    sides = text
                elif name == "print-color-mode":
                    color = text
                elif name == "print-scaling":
                    scaling = text
            ext = "pdf" if document[:4] == b"%PDF" else "bin"
            path = os.path.join(OUT, "job_%d.%s" % (len(os.listdir(OUT)) + 1, ext))
            with open(path, "wb") as f:
                f.write(document)
            pages = document.count(b"/Type /Page ") + document.count(b"/Type /Page\n")
            print("[IPP] Print-Job name=%r media=%s sides=%s color=%s scaling=%s bytes=%d pages~%d -> %s"
                  % (job_name, media, sides, color, scaling, len(document), pages, path))
            resp = b"\x01\x01" + u16(0x0000) + rid + b"\x01"
            resp += s(0x47, "attributes-charset", "utf-8")
            resp += s(0x48, "attributes-natural-language", "zh-cn")
            resp += s(0x41, "status-message", "successful-ok")
            resp += b"\x02"
            resp += integer("job-id", 42)
            resp += s(0x45, "job-uri", "ipp://10.0.2.2:%d/jobs/42" % PORT)
            resp += enum("job-state", 3)
            resp += b"\x03"
            self.reply(resp)
            return

        print("[IPP] unsupported op 0x%04x" % op)
        resp = b"\x01\x01" + u16(0x0501) + rid + b"\x01"
        resp += s(0x47, "attributes-charset", "utf-8")
        resp += s(0x48, "attributes-natural-language", "zh-cn")
        resp += s(0x41, "status-message", "operation-not-supported")
        resp += b"\x03"
        self.reply(resp)

    def reply(self, payload):
        self.send_response(200)
        self.send_header("Content-Type", "application/ipp")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == "__main__":
    print("IPP test server on port %d, output %s" % (PORT, OUT))
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
