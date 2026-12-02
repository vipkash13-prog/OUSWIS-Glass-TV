"""A tiny Xtream Codes panel for the emulator test: two films (French tagged, Arabic tagged), no series, and one
video file served with byte ranges. Usage: fake-xtream.py <port> <video.mp4>"""
import http.server
import json
import os
import sys
from urllib.parse import urlparse, parse_qs

PORT, VIDEO = int(sys.argv[1]), sys.argv[2]
CATS = [{"category_id": "1", "category_name": "Arabic Movies"}, {"category_id": "2", "category_name": "FR Films"}]
FILMS = [
    {"stream_id": 11, "name": "FR - Film Test (2026) (IT)", "stream_icon": "", "added": "200", "container_extension": "mp4", "category_id": "2"},
    {"stream_id": 12, "name": "AR - فيلم عربي (2025)", "stream_icon": "", "added": "100", "container_extension": "mp4", "category_id": "1"},
]


class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        sys.stderr.write("fake-xtream: " + (a[0] % a[1:]) + "\n")

    def send_json(self, obj):
        b = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path)
        if u.path.endswith("player_api.php"):
            action = parse_qs(u.query).get("action", [""])[0]
            return self.send_json({
                "": {"user_info": {"auth": 1}, "server_info": {}},
                "get_vod_categories": CATS, "get_vod_streams": FILMS,
                "get_series_categories": [], "get_series": [],
            }.get(action, []))
        if u.path.startswith("/movie/"):
            size = os.path.getsize(VIDEO)
            start, end = 0, size - 1
            rng = self.headers.get("Range")
            if rng and rng.startswith("bytes="):
                a, _, b = rng[6:].partition("-")
                start = int(a or 0)
                end = int(b) if b else size - 1
                self.send_response(206)
                self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
            else:
                self.send_response(200)
            self.send_header("Content-Type", "video/mp4")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(end - start + 1))
            self.end_headers()
            with open(VIDEO, "rb") as f:
                f.seek(start)
                left = end - start + 1
                while left > 0:
                    chunk = f.read(min(65536, left))
                    if not chunk:
                        break
                    try:
                        self.wfile.write(chunk)
                    except (BrokenPipeError, ConnectionResetError):
                        return
                    left -= len(chunk)
            return
        self.send_response(404)
        self.end_headers()


http.server.ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
