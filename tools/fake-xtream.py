"""A tiny Xtream Codes panel for the emulator test: two films (French tagged, Arabic tagged), one series, live channels
(two copies of beIN SPORTS 1, beIN SPORTS 2, two American Peacock channels, an American ESPN channel, an adult channel, a general channel) whose guides carry the real
matches of the coming days (read from the same public feed the app uses): every match on beIN SPORTS 1 (both copies)
(except event ids divisible by 3, which no guide names),
the adult and the general channel; matches with an even event id on beIN SPORTS 2 as well. One video file, served
with byte ranges, for films and channels.
It also stands in for the Arabic match site (Yallakora's match-center page, same markup) that names each match's
channel: on <port>, by event id (id % 4): 0 and 1 on "beIN SPORTS 1" (four copies in the panel: HD, FHD, SD, 4K),
2 on "beIN SPORTS 4", 3 on "ثمانية 1" (the panel calls it "SA| THMANYAH 1 HD"); on <port>+1, no match has a
channel; on <port>+2, every match on "AD Sports 7", which the panel doesn't have; on <port>+3, no channel, the
Saudi league (whose rights holder is ثمانية); on <port>+4, no channel, the Italian league (its rights holder: STC TV
SPORTS 1, here only as «SPO: STC 1 ᴿᴬᵂ», next to the heading «##### STARZPLAY SPORT F #####»). The teams are written "نادي <name>". Filgoal answers an empty page.
Usage: fake-xtream.py <port> <video.mp4>"""
import http.server
import base64
import datetime
import json
import os
import sys
import time
import urllib.request
from urllib.parse import urlparse, parse_qs

PORT, VIDEO = int(sys.argv[1]), sys.argv[2]
CATS = [{"category_id": "1", "category_name": "Arabic Movies"}, {"category_id": "2", "category_name": "FR Films"}]
FILMS = [
    {"stream_id": 11, "name": "FR - Film Test (2026) (IT)", "stream_icon": "http://10.0.2.2:%d/img/p11.png" % PORT, "added": "200", "container_extension": "mp4", "category_id": "2",
     "backdrop_path": ["http://10.0.2.2:%d/img/b11.png" % PORT]},
    {"stream_id": 12, "name": "AR - فيلم عربي (2025)", "stream_icon": "http://10.0.2.2:%d/img/p12.png" % PORT, "added": "100", "container_extension": "mp4", "category_id": "1"},
    # named only in Persian, as some panels do: the home leaves it out
    {"stream_id": 13, "name": "حلزون سفید (2025)", "stream_icon": "http://10.0.2.2:%d/img/p13.png" % PORT, "added": "150", "container_extension": "mp4", "category_id": "2"},
]

# one series (a Latin name, so the Arabic film stays first on the home), one season of two episodes
# (an episode added today: the poster's «حلقات جديدة» badge)
SERIES = [{"series_id": 501, "name": "Series Test", "cover": "http://10.0.2.2:%d/img/p501.png" % PORT, "last_modified": str(int(time.time()) - 3600), "category_id": "1"}]
SERIES_INFO = {"info": {"name": "Series Test"}, "episodes": {"1": [
    {"id": "9001", "episode_num": "1", "title": "Series Test S01E01", "container_extension": "mp4", "season": "1"},
    {"id": "9002", "episode_num": "2", "title": "Series Test S01E02", "container_extension": "mp4", "season": "1"}]}}
# GET /slow/on makes the live channels' list answer 25 s late (a big panel), /slow/off as before
SLOW = {"on": False}

# GET /big/on: a panel the size of the viewer's (thousands of channels, films and series, a guide for every channel),
# with its STC sections, PPV channels and decorated names; /big/off as before.
BIG = {"on": False}
def big_panel():
    cats = [{"category_id": "200", "category_name": "STC EXCLUSIVE ᴴᴰ"}, {"category_id": "201", "category_name": "STC EXCLUSIVE ʰᵉᵛᶜ"},
            {"category_id": "202", "category_name": "AR | beIN SPORTS"}, {"category_id": "203", "category_name": "AR | EVENTS PPV"}]
    cats += [{"category_id": str(300 + i), "category_name": "AR | Group %d" % i} for i in range(60)]
    live = []
    sid = 20000
    for tag, cat in (("ᴴᴰ", "200"), ("ʰᵉᵛᶜ", "201")):
        for n in ("STC TV SPORTS 1", "STC TV SPORTS 2", "STC TV THMANYAH", "THMANYAH.1", "THMANYAH.2", "THMANYAH.3", "STARZPLAY SPORTS 1", "STARZPLAY SPORTS 2"):
            sid += 1; live.append({"stream_id": sid, "name": "STC: %s %s" % (n, tag), "category_id": cat})
    for i in range(1, 10):
        for q in ("HD", "FHD", "SD", "4K"):
            sid += 1; live.append({"stream_id": sid, "name": "AR| beIN SPORTS %d %s" % (i, q), "category_id": "202"})
    for i in range(1, 60):
        sid += 1; live.append({"stream_id": sid, "name": "◉: THMANYAH MINASA PPV %d" % i, "category_id": "203"})
    for i in range(6000):
        sid += 1; live.append({"stream_id": sid, "name": "AR| Channel %d HD" % i, "category_id": str(300 + i % 60)})
    vod = [{"stream_id": 100000 + i, "name": ("AR - فيلم رقم %d (2024)" % i) if i % 3 else ("EN - Film %d (2023)" % i),
            "stream_icon": "http://10.0.2.2:%d/img/p%d.png" % (PORT, 100000 + i), "added": str(1700000000 + i), "container_extension": "mp4",
            "category_id": "1"} for i in range(20000)]
    series = [{"series_id": 200000 + i, "name": ("AR - مسلسل رقم %d" % i) if i % 2 else ("EN - Series %d" % i),
               "cover": "http://10.0.2.2:%d/img/p%d.png" % (PORT, 200000 + i), "last_modified": str(1700000000 + i), "category_id": "1"} for i in range(5000)]
    return cats, live, vod, series
BIG_DATA = {}

def big_guide(sid):
    now = int(time.time())
    items = []
    for k in range(12):
        t = base64.b64encode(("Al Ahli vs Al Faisaly" if k == 3 else "Programme %d on %d" % (k, sid)).encode()).decode()
        items.append({"title": t, "start_timestamp": str(now - 3600 + k * 1800), "stop_timestamp": str(now - 1800 + k * 1800)})
    return {"epg_listings": items}

LIVE_CATS = [{"category_id": "10", "category_name": "AR | Sports"}, {"category_id": "11", "category_name": "Adult XXX"},
             {"category_id": "12", "category_name": "AR | General"}, {"category_id": "13", "category_name": "SPORT 4K ▶ رياضة"}]
LIVE = [
    {"stream_id": 101, "name": "AR| beIN SPORTS 1 HD", "category_id": "10"},
    {"stream_id": 104, "name": "FR| beIN SPORTS 1 4K", "category_id": "10"},
    {"stream_id": 102, "name": "beIN SPORTS 2", "category_id": "10"},
    {"stream_id": 103, "name": "XXX Hot Sports", "category_id": "11"},
    {"stream_id": 105, "name": "MBC 1", "category_id": "12"},
    # American channels in the sports section, as real panels have them: one with a show at each kickoff, one with
    # the match's highlights; neither carries the match, so neither may ever be offered.
    {"stream_id": 106, "name": "US (Peacock 002) | Goal Rush: Matchweek 13 (2026)", "category_id": "10"},
    {"stream_id": 107, "name": "US (Peacock 027) | Goal Rush: Matchweek 14 (2026)", "category_id": "10"},
    # an American channel whose guide does name every match: still never offered (only beIN SPORTS is)
    {"stream_id": 108, "name": "US| ESPN 2 HD", "category_id": "10"},
    # two more copies of beIN SPORTS 1 (the player offers the four as qualities)
    {"stream_id": 109, "name": "beIN SPORTS 1 FHD", "category_id": "10"},
    {"stream_id": 110, "name": "AR| beIN SPORTS 1 SD", "category_id": "10"},
    {"stream_id": 111, "name": "AR| beIN SPORTS 4 HD", "category_id": "10"},
    {"stream_id": 112, "name": "SA| THMANYAH 1 HD", "category_id": "10"},
    # the viewer's SPORT 4K section: its headings (never channels) and STC's channels under their short names
    {"stream_id": 113, "name": "##### STARZPLAY SPORT F #####", "category_id": "13"},
    {"stream_id": 114, "name": "SPO: STC 1 ᴿᴬᵂ", "category_id": "13"},
    {"stream_id": 115, "name": "##### SPORT 4K #####", "category_id": "13"},
]
LEAGUES = ["ksa.1", "ksa.kings.cup", "afc.champions", "afc.cup", "fifa.world", "fifa.worldq.afc", "fifa.friendly",
           "uefa.champions", "uefa.europa", "eng.1", "esp.1", "ita.1", "ger.1", "fra.1"]


LEAGUE = {}
LEAGUE_AR = {"ksa.1": "الدوري السعودي", "ksa.kings.cup": "كأس الملك", "afc.champions": "دوري أبطال آسيا للنخبة",
             "afc.cup": "دوري أبطال آسيا 2", "fifa.world": "كأس العالم", "fifa.worldq.afc": "تصفيات كأس العالم - آسيا",
             "fifa.friendly": "مباريات ودية دولية", "uefa.champions": "دوري أبطال أوروبا", "uefa.europa": "الدوري الأوروبي",
             "eng.1": "الدوري الإنجليزي", "esp.1": "الدوري الإسباني", "ita.1": "الدوري الإيطالي", "ger.1": "الدوري الألماني",
             "fra.1": "الدوري الفرنسي"}


def real_matches():
    """(event id, kickoff seconds, home, away) for the coming week, from the public feed the app reads."""
    today = datetime.date.today()
    months = sorted({today.strftime("%Y%m"), (today + datetime.timedelta(days=7)).strftime("%Y%m")})
    out = []
    for lg in LEAGUES:
        for m in months:
            try:
                url = "https://site.api.espn.com/apis/site/v2/sports/soccer/%s/scoreboard?dates=%s&limit=1000" % (lg, m)
                data = json.load(urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "test"}), timeout=20))
            except Exception as e:
                sys.stderr.write("fake-xtream: feed %s %s: %s\n" % (lg, m, e))
                continue
            for e in data.get("events", []):
                try:
                    comp = e["competitions"][0]
                    teams = {c["homeAway"]: c["team"]["displayName"] for c in comp["competitors"]}
                    k = int(datetime.datetime.strptime(e["date"].replace("Z", "+0000"), "%Y-%m-%dT%H:%M%z").timestamp())
                    out.append((int(e["id"]), k, teams["home"], teams["away"]))
                    LEAGUE[int(e["id"])] = lg
                except Exception:
                    pass
    now = time.time()
    out = [x for x in out if x[1] + 3 * 3600 > now and x[1] < now + 8 * 86400]
    sys.stderr.write("fake-xtream: %d real matches in the guides\n" % len(out))
    return sorted(set(out), key=lambda x: x[1])


_matches = None
_lock = __import__("threading").Lock()


def matches():
    """Read once, on the first guide request (so the panel answers at once when it starts)."""
    global _matches
    with _lock:
        if _matches is None:
            _matches = real_matches()
        return _matches


def guide(stream_id):
    items = []
    for eid, k, home, away in matches():
        if stream_id == 102 and eid % 2:
            continue
        if stream_id in (101, 102, 104) and eid % 3 == 0:   # no channel's guide names it: the carrier is unknown
            continue
        title = {106: "Goal Rush: Matchweek 13", 107: "Highlights: %s vs %s" % (home, away)}.get(stream_id, "Live: %s vs %s" % (home, away))
        t = base64.b64encode(title.encode()).decode()
        items.append({"title": t, "start_timestamp": str(k - 15 * 60), "stop_timestamp": str(k + 4 * 3600)})
    return {"epg_listings": items}


def channel_for(eid):
    return ["beIN SPORTS 1", "beIN SPORTS 1", "beIN SPORTS 4", "ثمانية 1"][eid % 4]


def yalla_page(date, mode):
    """Yallakora's markup for one day (date MM/DD/YYYY; times in Cairo time, as the site writes them): a card per
    competition (its name in <h2>), each match with its state class, channel, time, score and team names in <p>.
    mode 0: the channels by event id; 1: no channel, in a competition without a rights holder (كأس العالم للأندية);
    2: a channel the panel lacks (AD Sports 7); 3: no channel, in the Saudi league (its rights holder: ثمانية)."""
    from zoneinfo import ZoneInfo
    cairo = ZoneInfo("Africa/Cairo")
    now = time.time()
    cards = {}
    for eid, k, home, away in matches():
        if datetime.datetime.fromtimestamp(k, cairo).strftime("%m/%d/%Y") != date:
            continue
        comp = {1: "كأس العالم للأندية", 3: "الدوري السعودي", 4: "الدوري الإيطالي"}.get(mode, LEAGUE_AR.get(LEAGUE.get(eid), "الدوري الإنجليزي"))
        state = "now" if k <= now < k + 7200 else "future" if k > now else "finish"
        cards.setdefault(comp, []).append(
            '<div liveScoreMatchId="%d" class="item %s liItem"><a href="/m/%d" title="تفاصيل المباراة"><div class="allData">'
            '<div class="channel icon-channel">%s</div><div class="topData"><div class="date">الجولة</div>'
            '<div class="matchStatus"><span>لم تبدأ</span></div></div><div class="teamCntnr"><div class="teamsData">'
            '<div class="teams teamA"><p>نادي %s</p></div><div class="MResult"><span class="score">%s</span><span>-</span>'
            '<span class="score">%s</span><span class="time">%s</span></div><div class="teams teamB"><p>نادي %s</p></div>'
            '</div></div></div></a></div>' % (eid, state, eid, {0: channel_for(eid), 1: "", 2: "AD Sports 7", 3: "", 4: ""}[mode], home,
                                               *(("1", "0") if state == "now" else ("-", "-")),   # a match on: a score, as the site writes it
                                               datetime.datetime.fromtimestamp(k, cairo).strftime("%H:%M"), away))
    out = ['<html><body><section class="mtchCntrContainer maxWidth">']
    for n, (comp, items) in enumerate(cards.items()):
        out.append('<div class="%d matchCard matchesList"><div class="title"><a class="tourTitle" href="/t"><h2>\n %s\n</h2></a></div>'
                   '<div class="ul">%s</div></div>' % (3000 + n, comp, "".join(items)))
    out.append("</section></body></html>")
    return "".join(out)


def picture(name):
    """Stand-in pictures, so the test's screenshot shows how posters and backdrops sit: p<id>.png a poster (2:3),
    b<id>.png a wide backdrop (16:9), each a colour gradient with shapes."""
    import io
    from PIL import Image, ImageDraw
    wide = name.startswith("b")
    w, h = (1280, 720) if wide else (300, 450)
    seed = sum(map(ord, name))
    top, bottom = ((40 + seed * 7) % 200, (30 + seed * 3) % 120, (90 + seed * 5) % 200), ((seed * 11) % 120, 10, (seed * 13) % 80)
    img = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / h
        d.line([(0, y), (w, y)], fill=tuple(int(a + (b - a) * t) for a, b in zip(top, bottom)))
    for i in range(6):
        x = (seed * (i + 3) * 37) % w
        r = (h // 6) * (1 + i % 3)
        d.ellipse([x - r, h // 2 - r + i * 20, x + r, h // 2 + r + i * 20], outline=(255, 210, 120), width=6)
    out = io.BytesIO()
    img.save(out, "PNG")
    return out.getvalue()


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

    def send_png(self, b):
        self.send_response(200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def send_html(self, text):
        b = text.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        u = urlparse(self.path)
        if u.path.startswith("/img/"):
            return self.send_png(picture(u.path[5:]))
        if u.path.startswith("/yallakora/"):
            return self.send_html(yalla_page(parse_qs(u.query).get("date", [""])[0], self.server.server_port - PORT))
        if u.path in ("/big/on", "/big/off"):
            BIG["on"] = u.path.endswith("on")
            if BIG["on"] and not BIG_DATA:
                BIG_DATA["d"] = big_panel()
            return self.send_json({"big": BIG["on"]})
        if u.path in ("/slow/on", "/slow/off"):
            SLOW["on"] = u.path.endswith("on")
            return self.send_json({"slow": SLOW["on"]})
        if u.path.startswith("/kooora/"):
            return self.send_html("<html><body></body></html>")
        if u.path.startswith("/filgoal/"):
            return self.send_html("<html><body></body></html>")
        if u.path.endswith("player_api.php"):
            q = parse_qs(u.query)
            action = q.get("action", [""])[0]
            if BIG["on"]:
                cats, live, vod, series = BIG_DATA["d"]
                if action == "get_short_epg":
                    return self.send_json(big_guide(int(q.get("stream_id", ["0"])[0])))
                if action == "get_series_info":
                    return self.send_json(SERIES_INFO)
                return self.send_json({
                    "get_live_categories": cats, "get_live_streams": live,
                    "": {"user_info": {"auth": 1}, "server_info": {}},
                    "get_vod_categories": CATS, "get_vod_streams": vod,
                    "get_series_categories": [], "get_series": series,
                }.get(action, []))
            if action == "get_short_epg":
                sid = int(q.get("stream_id", ["0"])[0])
                return self.send_json(guide(sid) if sid in (101, 102, 103, 104, 105, 106, 107, 108) else {"epg_listings": []})
            if action == "get_live_streams" and SLOW["on"]:
                time.sleep(25)
            if action == "get_series_info":
                return self.send_json(SERIES_INFO)
            return self.send_json({
                "get_live_categories": LIVE_CATS, "get_live_streams": LIVE,
                "": {"user_info": {"auth": 1}, "server_info": {}},
                "get_vod_categories": CATS, "get_vod_streams": FILMS,
                "get_series_categories": [], "get_series": SERIES,
            }.get(action, []))
        if u.path.startswith("/movie/") or u.path.startswith("/live/"):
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


import threading
for extra in (1, 2, 3, 4):
    threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", PORT + extra), H).serve_forever, daemon=True).start()
http.server.ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
