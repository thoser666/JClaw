#!/usr/bin/env python3
"""Lokaler Mock-Server fuer die CI-Tests der Setup-Skripte.

Beantwortet die Endpunkte, die der Doctor-Check abfragt:
  GET /api/v1/gateway/health   -> 200 {"status":"UP"}
  GET /api/v1/gateway/ready    -> 200 UP oder 503 DOWN (--ready up|down)
  GET /api/v1/auth/tokens      -> 401 (--auth on) oder 200 (--auth off)
  GET /api/tags                -> 200 mit den Modellen aus --models
"""

import argparse
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from socketserver import TCPServer


class LocalHTTPServer(HTTPServer):
    """HTTPServer nur fuer 127.0.0.1, ohne reverse DNS beim Binden."""

    def server_bind(self):
        TCPServer.server_bind(self)
        self.server_name = "127.0.0.1"
        self.server_port = self.server_address[1]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--ready-file", default=None)
    parser.add_argument("--auth", choices=["on", "off"], default="off")
    parser.add_argument("--ready", choices=["up", "down"], default="up")
    parser.add_argument("--models", default="qwen3:8b")
    args = parser.parse_args()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *unused):
            """Access-Logs des lokalen Test-Mocks unterdruecken."""

        def do_GET(self):
            path = self.path.split("?", 1)[0]
            if path == "/api/v1/gateway/health":
                self._send(200, {"status": "UP", "uptime": 1})
            elif path == "/api/v1/gateway/ready":
                if args.ready == "up":
                    self._send(200, {
                        "status": "UP",
                        "commands": None,
                        "checks": {
                            "model": {"status": "UP", "detail": "Modell geladen"},
                            "database": {"status": "UP", "detail": "Abfrage erfolgreich"},
                        },
                    })
                else:
                    self._send(503, {
                        "status": "DOWN",
                        "checks": {
                            "model": {"status": "DOWN", "detail": "Ollama nicht erreichbar"},
                            "database": {"status": "UP", "detail": "Abfrage erfolgreich"},
                        },
                    })
            elif path == "/api/v1/auth/tokens":
                if args.auth == "on":
                    self._send(401, {"error": "Authentifizierung erforderlich."})
                else:
                    self._send(200, [])
            elif path == "/api/tags":
                models = [
                    {"name": name.strip(), "model": name.strip()}
                    for name in args.models.split(",")
                    if name.strip()
                ]
                self._send(200, {"models": models})
            else:
                self._send(404, {"error": "not found"})

        def _send(self, code, payload):
            body = json.dumps(payload).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    # Lokaler Test-Mock: HTTP ist hier gewollt, nur an 127.0.0.1 gebunden.
    server = LocalHTTPServer(("127.0.0.1", args.port), Handler)  # NOSONAR
    if args.ready_file:
        # Pfad kommt nur aus dem lokalen Testskript, nicht aus Modell-Eingaben.
        with open(args.ready_file, "w", encoding="utf-8") as ready:  # NOSONAR
            ready.write(str(server.server_address[1]))
    server.serve_forever()  # NOSONAR: lokaler HTTP-Test-Mock auf 127.0.0.1


if __name__ == "__main__":
    main()
