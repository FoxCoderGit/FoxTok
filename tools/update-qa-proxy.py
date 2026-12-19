"""Isolate TLS transport differences between Windows Node and Android emulator."""
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import ssl
import time

QA = Path(__file__).resolve().parent.parent / ".local/update-qa"


class Proxy(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        backend = http.client.HTTPConnection("127.0.0.1", 18790, timeout=60)
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 <= length <= 64 * 1024 * 1024:
                self.send_error(413)
                return
            body = self.rfile.read(length) if length else None
            headers = {key: value for key, value in self.headers.items()
                       if key.lower() not in {"host", "connection", "transfer-encoding"}}
            backend.request(self.command, self.path, body, headers)
            response = backend.getresponse()
            content = response.read()
            if self.path.startswith("/v1/artifacts/") and (QA / "tamper-artifact").exists() and content:
                content = content[:-1] + bytes([content[-1] ^ 1])
            self.send_response(response.status)
            for key, value in response.getheaders():
                if key.lower() not in {"content-length", "connection", "transfer-encoding"}:
                    self.send_header(key, value)
            self.send_header("Content-Length", str(len(content)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.flush()
            for offset in range(0, len(content), 1024):
                self.wfile.write(content[offset:offset + 1024])
                self.wfile.flush()
                time.sleep(0.003)
            self.close_connection = True
        finally:
            backend.close()

    do_POST = do_GET
    do_PUT = do_GET
    do_DELETE = do_GET

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    server = ThreadingHTTPServer(("127.0.0.1", 18789), Proxy)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(str(QA / "cert.pem"), str(QA / "key.pem"))
    server.socket = context.wrap_socket(server.socket, server_side=True)
    print("QA TLS proxy ready", flush=True)
    server.serve_forever()
