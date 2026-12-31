#!/usr/bin/env python3
"""Mock openHAB server with cloud notifications, for testing the app on an emulator. See SKILL.md."""

import argparse
import json
import struct
import zlib
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse


def notification(index, tag=None, **payload):
    created = datetime.now(timezone.utc) - timedelta(minutes=47 * index)
    title = f"#{index} " + (f"tag {tag}" if tag else "empty tag" if tag == "" else "no tag")
    payload = {"type": "notification", "title": title, "message": f"Mock message {index}", **payload}
    if tag is not None:
        payload["tag"] = tag
    return {
        "_id": f"mock-{index}",
        "message": payload["message"],
        "created": created.strftime("%Y-%m-%dT%H:%M:%S.000Z"),
        "payload": payload,
    }


def with_tags(tags):
    return [notification(i, tag) for i, tag in enumerate(tags)]


def rich(base):
    return [
        notification(0, "Camera", **{"media-attachment-url": f"{base}/image.png"}),
        notification(
            1,
            "Alarm",
            actions=[
                {"title": "Turn off", "action": "command:MockItem:OFF"},
                {"title": "Website", "action": "https://www.openhab.org"},
            ],
        ),
        *(notification(i, "Door", **{"reference-id": "door"}) for i in range(2, 5)),
        notification(5),
    ]


SCENARIOS = {
    "mixed": lambda base: with_tags(["Alarm", None, "Info", "Alarm", "", None, "Info", "Alarm"]),
    "tagged": lambda base: with_tags(["Alarm", "Info", "Alarm"]),
    "untagged": lambda base: with_tags([None, "", None]),
    "rich": rich,
    "many": lambda base: with_tags([["Alarm", "Info", None][i % 3] for i in range(250)]),
    "empty": lambda base: [],
}


def png(width=320, height=180):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    rows = b"".join(
        b"\0" + b"".join(bytes((x * 255 // width, y * 255 // height, 128)) for x in range(width))
        for y in range(height)
    )
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        path = url.path.rstrip("/")
        base = self.server.base_url
        sitemap = f"{base}/rest/sitemaps/mock"

        if path == "/image.png":
            self.reply(png(), "image/png")
        elif path.startswith("/scenario/") and path.split("/")[2] in SCENARIOS:
            self.server.scenario = path.split("/")[2]
            self.reply_json({"scenario": self.server.scenario})
        elif path == "/api/v1/settings/notifications":
            self.reply_json({"gcm": {"senderId": "1"}})
        elif path == "/api/v1/proxyurl":
            self.reply_json({"url": f"{base}/"})
        elif path == "/api/v1/notifications":
            query = parse_qs(url.query)
            skip = int(query.get("skip", ["0"])[0])
            limit = int(query.get("limit", ["10"])[0])
            self.reply_json(SCENARIOS[self.server.scenario](base)[skip : skip + limit])
        elif path == "/rest":
            self.reply_json({"version": "8", "links": [{"type": "sitemaps", "url": f"{base}/rest/sitemaps"}]})
        elif path == "/rest/sitemaps":
            self.reply_json(
                [{"name": "mock", "label": "Mock", "link": sitemap, "homepage": {"link": f"{sitemap}/mock"}}]
            )
        elif path == "/rest/sitemaps/mock/mock":
            widget = {"widgetId": "00", "type": "Text", "label": "Mock sitemap", "icon": "text", "widgets": []}
            self.reply_json(
                {"id": "mock", "title": "Mock", "link": f"{sitemap}/mock", "leaf": True, "widgets": [widget]}
            )
        else:
            self.send_error(404)

    def reply_json(self, data):
        self.reply(json.dumps(data).encode(), "application/json")

    def reply(self, body, content_type):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8091)
    parser.add_argument("--scenario", choices=SCENARIOS, default="mixed")
    args = parser.parse_args()

    # The emulator reaches the loopback interface of the host at 10.0.2.2
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    server.base_url = f"http://10.0.2.2:{args.port}"
    server.scenario = args.scenario
    server.serve_forever()


if __name__ == "__main__":
    main()
