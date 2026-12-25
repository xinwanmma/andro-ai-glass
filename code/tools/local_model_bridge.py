"""Expose the local oMLX chat API to one phone on the same Wi-Fi network.

The bridge does not store a model key. It forwards the app's Authorization header
to oMLX, which continues to enforce its own authentication.
"""

import argparse
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Bridge(BaseHTTPRequestHandler):
    allowed_ip = ""
    upstream_port = 12089

    def _allowed(self):
        if self.client_address[0] != self.allowed_ip:
            self.send_error(403, "Phone IP is not allowed")
            return False
        if self.path not in ("/v1/models", "/v1/chat/completions"):
            self.send_error(404)
            return False
        if not self.headers.get("Authorization", "").startswith("Bearer "):
            self.send_error(401, "Model API key is required")
            return False
        return True

    def do_GET(self):
        self._forward("GET")

    def do_POST(self):
        self._forward("POST")

    def _forward(self, method):
        if not self._allowed():
            return
        length = int(self.headers.get("Content-Length", "0"))
        if length > 2 * 1024 * 1024:
            self.send_error(413)
            return
        body = self.rfile.read(length) if length else None
        connection = http.client.HTTPConnection("127.0.0.1", self.upstream_port, timeout=180)
        try:
            connection.request(method, self.path, body, {
                "Authorization": self.headers["Authorization"],
                "Content-Type": self.headers.get("Content-Type", "application/json"),
                "Accept": self.headers.get("Accept", "application/json"),
            })
            response = connection.getresponse()
            self.send_response(response.status)
            self.send_header("Content-Type", response.getheader("Content-Type", "application/json"))
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Connection", "close")
            self.end_headers()
            while chunk := response.read1(16384):
                self.wfile.write(chunk)
                self.wfile.flush()
        except (OSError, http.client.HTTPException) as error:
            self.log_error("upstream request failed: %s", error)
            if not self.wfile.closed:
                try:
                    self.send_error(502, "Local model is unavailable")
                except OSError:
                    pass
        finally:
            connection.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--listen", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=12090)
    parser.add_argument("--allow-ip", required=True)
    parser.add_argument("--upstream-port", type=int, default=12089)
    options = parser.parse_args()
    Bridge.allowed_ip = options.allow_ip
    Bridge.upstream_port = options.upstream_port
    server = ThreadingHTTPServer((options.listen, options.port), Bridge)
    print(f"Local model bridge listening on {options.listen}:{options.port} for {options.allow_ip}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
