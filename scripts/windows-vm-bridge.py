#!/usr/bin/env python3
import argparse
import http.server
import pathlib
import shlex
import subprocess
import urllib.parse


class VmBridgeHandler(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    ssh_host = "override@127.0.0.1"
    ssh_port = 2222
    backend_port = 18088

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
        target = pathlib.Path(self.directory, parsed.path.lstrip("/"))
        if parsed.path != "/" and not target.exists():
            self.path = "/index.html"
        super().do_GET()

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
        body = self.rfile.read(length) if length else b""
        url = f"http://127.0.0.1:{self.backend_port}{self.path}"
        remote_parts = [
            "curl", "-sS", "--max-time", "120", "-X", self.command,
            "-H", "Content-Type: application/json",
        ]
        forwarded_headers = (
            "Authorization",
            "Idempotency-Key",
            "X-Actor-Id",
            "X-Actor-Type",
            "X-Actor-Roles",
            "X-Actor-Permissions",
        )
        for header_name in forwarded_headers:
            header_value = self.headers.get(header_name)
            if header_value:
                remote_parts.extend(["-H", f"{header_name}: {header_value}"])
        if body:
            remote_parts.extend(["--data-binary", "@-"])
        remote_parts.extend(["-w", "\n__SAFEOPS_HTTP_STATUS__:%{http_code}", url])
        remote_command = " ".join(shlex.quote(part) for part in remote_parts)
        command = [
            "ssh", "-p", str(self.ssh_port), "-o", "BatchMode=yes",
            "-o", "ConnectTimeout=15", self.ssh_host, remote_command,
        ]
        try:
            result = subprocess.run(command, input=body, capture_output=True, timeout=140, check=False)
            marker = b"\n__SAFEOPS_HTTP_STATUS__:"
            payload, separator, status_bytes = result.stdout.rpartition(marker)
            if result.returncode != 0 or not separator:
                detail = result.stderr.decode("utf-8", errors="replace").strip()
                self._error(502, f"VM bridge failed: {detail or 'invalid remote response'}")
                return
            status = int(status_bytes.strip())
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
        except (OSError, subprocess.TimeoutExpired, ValueError) as exception:
            self._error(502, f"VM bridge failed: {exception}")

    def _error(self, status, message):
        payload = message.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Serve SafeOps UI and proxy API to a VM through SSH commands")
    parser.add_argument("--directory", required=True)
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=15175)
    parser.add_argument("--ssh-host", default="override@127.0.0.1")
    parser.add_argument("--ssh-port", type=int, default=2222)
    parser.add_argument("--backend-port", type=int, default=18088)
    args = parser.parse_args()

    VmBridgeHandler.ssh_host = args.ssh_host
    VmBridgeHandler.ssh_port = args.ssh_port
    VmBridgeHandler.backend_port = args.backend_port
    handler = lambda *handler_args, **handler_kwargs: VmBridgeHandler(
        *handler_args, directory=args.directory, **handler_kwargs
    )
    server = http.server.ThreadingHTTPServer((args.bind, args.port), handler)
    print(f"SafeOps VM bridge: http://{args.bind}:{args.port}", flush=True)
    server.serve_forever()
