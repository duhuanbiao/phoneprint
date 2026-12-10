import struct, sys, urllib.request

def u16(n): return struct.pack(">H", n)
def u32(n): return struct.pack(">I", n)
def attr(tag, name, value):
    nb = name.encode()
    vb = value if isinstance(value, bytes) else value.encode()
    return bytes([tag]) + u16(len(nb)) + nb + u16(len(vb)) + vb

rid = u32(7)
req = b"\x01\x01" + u16(0x000B) + rid + b"\x01"
req += attr(0x47, "attributes-charset", "utf-8")
req += attr(0x48, "attributes-natural-language", "zh-cn")
req += attr(0x45, "printer-uri", "ipp://127.0.0.1:8631/ipp/print")
req += b"\x03"

r = urllib.request.Request("http://127.0.0.1:8631/ipp/print", data=req,
                           headers={"Content-Type": "application/ipp"})
resp = urllib.request.urlopen(r, timeout=5).read()
print("status:", hex(struct.unpack(">H", resp[2:4])[0]), "len:", len(resp))
pos = 8
while pos < len(resp):
    tag = resp[pos]; pos += 1
    if tag == 3: break
    if tag < 0x10: continue
    nl = struct.unpack(">H", resp[pos:pos+2])[0]; pos += 2
    name = resp[pos:pos+nl].decode("utf-8", "replace"); pos += nl
    vl = struct.unpack(">H", resp[pos:pos+2])[0]; pos += 2
    val = resp[pos:pos+vl]; pos += vl
    if tag in (0x21, 0x23) and vl == 4:
        print(name, "=", struct.unpack(">I", val)[0])
    elif vl < 80:
        print(name, "=", val.decode("utf-8", "replace"))
