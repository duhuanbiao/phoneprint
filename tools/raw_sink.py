"""接收 RAW 9100 数据并落盘，用于验证 XQX 位流。"""
import socket
import sys
import os

port = int(sys.argv[1]) if len(sys.argv) > 1 else 9100
out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "capture.xqx")

srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(("0.0.0.0", port))
srv.listen(1)
print("listening on %d -> %s" % (port, out), flush=True)

conn, addr = srv.accept()
print("connection from", addr, flush=True)
total = 0
with open(out, "wb") as f:
    while True:
        data = conn.recv(65536)
        if not data:
            break
        f.write(data)
        total += len(data)
conn.close()
srv.close()
print("received %d bytes -> %s" % (total, out), flush=True)
