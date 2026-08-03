#!/usr/bin/env python3
import argparse
import http.client
import http.server
import pathlib
import urllib.parse


class SafeOpsDemoHandler(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    backend_host = "127.0.0.1"
    backend_port = 8088

    def __init__(self, *args, directory=None, **kwargs):
        super().__init__(*args, directory=directory, **kwargs)

    def handle_expect_100(self):
        self.send_response_only(100)
        self.end_headers()
        return True

    def do_GET(self):
        if self._is_backend_path():
            self._proxy()
            return
        parsed = urllib.parse.urlsplit(self.path)
        relative = parsed.path.lstrip("/")
        target = pathlib.Path(self.directory, relative)
        if parsed.path != "/" and not target.exists():
            self.path = "/index.html"
        super().do_GET()

    def end_headers(self):
        path = urllib.parse.urlsplit(self.path).path
        if path in {"/", "/index.html"}:
            self.send_header("Cache-Control", "no-store, no-cache, must-revalidate")
            self.send_header("Pragma", "no-cache")
            self.send_header("Expires", "0")
        super().end_headers()

    def do_POST(self):
        self._proxy()

    def do_PUT(self):
        self._proxy()

    def do_PATCH(self):
        self._proxy()

    def do_DELETE(self):
        self._proxy()

    def _is_backend_path(self):
        path = urllib.parse.urlsplit(self.path).path
        return path == "/api" or path.startswith("/api/") or path == "/actuator" or path.startswith("/actuator/")

    def _proxy(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length) if length else None
        headers = {
            key: value
            for key, value in self.headers.items()
            if key.lower() not in {"host", "connection", "content-length", "transfer-encoding"}
        }
        headers["Host"] = f"{self.backend_host}:{self.backend_port}"
        connection = http.client.HTTPConnection(self.backend_host, self.backend_port, timeout=120)
        try:
            connection.request(self.command, self.path, body=body, headers=headers)
            response = connection.getresponse()
            payload = response.read()
            self.send_response(response.status, response.reason)
            for key, value in response.getheaders():
                if key.lower() not in {"connection", "content-length", "transfer-encoding"}:
                    self.send_header(key, value)
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        except (OSError, http.client.HTTPException) as exception:
            payload = f"SafeOps backend unavailable: {exception}".encode("utf-8")
            self.send_response(502)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        finally:
            connection.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Serve SafeOps web assets with same-origin backend proxy")
    parser.add_argument("--directory", required=True)
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=5173)
    parser.add_argument("--backend-port", type=int, default=8088)
    args = parser.parse_args()

    SafeOpsDemoHandler.backend_port = args.backend_port
    handler = lambda *handler_args, **handler_kwargs: SafeOpsDemoHandler(
        *handler_args, directory=args.directory, **handler_kwargs
    )
    server = http.server.ThreadingHTTPServer((args.bind, args.port), handler)
    print(f"SafeOps demo web gateway listening on {args.bind}:{args.port}", flush=True)
    server.serve_forever()
