package dev.koolest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Which channel broadcasts a match, as two Arabic football sites write it (Yallakora, then Filgoal), and the teams'
 * Arabic names as Yallakora writes them. Ported from OUSWIS TV's ChannelHints. ESPN stays the source of the matches and
 * scores: this only names the channel and the teams. Every request is made on a background thread, each address at
 * most once every 30 minutes (answers are cached on disk and in memory), and whatever goes wrong (no answer, a changed
 * page, an exception) only means there is no channel: the app then says the carrying channel is unknown.
 */
final class ChannelHints {
    private ChannelHints() {}

    static final String YALLA = "يلا كورة", FILGOAL = "فيل جول", KOOORA = "كووورة";
    private static final long TTL = 30 * 60_000L;       // one address, once in 30 minutes at most (failures too)
    static final long LIVE_TTL = 2 * 60_000L;            // Yallakora's page of a day with a match on: its score every 2 minutes
    static final long SOON_TTL = 10 * 60_000L;           // a kickoff within 2 hours: Yallakora's and Kooora's pages every 10 minutes
    /** A match kicks off within the next 2 hours (the app says so): the channels are often announced late. */
    static volatile boolean soon;
    private static final int DAYS = 3, MAX_BYTES = 2_000_000;
    private static final String FILE = "channel-hints2.json"; // 2: with the whole match card

    /** One match of a site's page: the two teams as the site spells them and the channel text. */
    static final class Row {
        final String site, day, home, away, channel;
        // Yallakora's whole card: its id, the competition, the state (its class: "future", "now", "finish"), the score,
        // the time (Cairo time, as the site writes it) and the teams' logos; empty when not known.
        String id = "", competition = "", state = "", homeScore = "", awayScore = "", time = "", homeLogo = "", awayLogo = "";
        Row(String site, String day, String home, String away, String channel) {
            this.site = site; this.day = day; this.home = home; this.away = away; this.channel = channel;
        }
    }

    /** Yallakora's matches of these days, as it lists them (names, channel, time, score), for the app's own match list. */
    static List<Row> yallaRows() {
        List<Row> out = new ArrayList<>();
        for (Row r : rows) if (r.site.equals(YALLA) && !r.id.isEmpty()) out.add(r);
        return out;
    }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ouswis-channel-hints"); t.setDaemon(true); return t;
    });
    private static final AtomicBoolean running = new AtomicBoolean();
    private static volatile List<Row> rows = new ArrayList<>();
    private static final java.util.Map<String, Long> fetched = new java.util.concurrent.ConcurrentHashMap<>();   // "site|day" → when
    private static volatile boolean loaded;
    private static volatile long dueAt;   // the earliest time any address may be asked again
    /** Told (on the worker thread) when the rows changed: the screen shows the sites' team names again. */
    static volatile Runnable onChange;
    /**
     * Only for the emulator test: the address of a stand-in for the two sites (http://10.0.2.2:port, the test
     * machine), so the test does not depend on what the real sites list that day. Null: the real sites.
     */
    static volatile String testBase;

    // MARK: reading for a match

    /** The channel texts the sites give for this match (Yallakora's first), "beIN SPORTS 4"; empty when none says. Safe on any thread. */
    static List<String> channelsFor(Match m) {
        List<String> out = new ArrayList<>();
        if (m == null) return out;
        List<Row> snapshot = rows;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String site : new String[] {YALLA, FILGOAL}) {
            for (Row r : snapshot) {
                if (!r.site.equals(site) || r.channel.isEmpty() || !sameMatch(r, m)) continue;
                for (String part : r.channel.split("\\s*(?:/|،|,|\\+|&| و )\\s*")) {
                    String clean = clean(part);
                    if (!clean.isEmpty() && seen.add(MatchTitles.channelKey(clean))) out.add(clean);
                }
            }
        }
        return out;
    }

    /** The channels one site gives for this match ([YALLA] or [FILGOAL]), as [channelsFor]. */
    static List<String> channelsFor(Match m, String site) {
        List<String> out = new ArrayList<>();
        if (m == null) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Row r : rows) {
            if (!r.site.equals(site) || r.channel.isEmpty() || !sameMatch(r, m)) continue;
            for (String part : r.channel.split("\\s*(?:/|،|,|\\+|&| و )\\s*")) {
                String clean = clean(part);
                if (!clean.isEmpty() && seen.add(MatchTitles.channelKey(clean))) out.add(clean);
            }
        }
        return out;
    }

    /**
     * Kooora's «where to watch» for this match: the platforms its broadcast schedule lists, in its order ("stc tv",
     * "starzplay", "Abu Dhabi Sports 1"…); the same teams within 3 hours of the kickoff. Empty when it doesn't list it.
     */
    static List<String> koooraFor(Match m) {
        List<String> out = new ArrayList<>();
        if (m == null) return out;
        for (Row r : rows) {
            if (!r.site.equals(KOOORA) || r.channel.isEmpty() || !sameMatch(r, m)) continue;
            try {
                long at = java.time.Instant.parse(r.time).toEpochMilli();
                if (m.getKickoff() > 0 && Math.abs(at - m.getKickoff()) > 3 * 3600_000L) continue;
            } catch (Exception e) { continue; }
            for (String part : r.channel.split(" / ")) if (!part.trim().isEmpty() && !out.contains(part.trim())) out.add(part.trim());
            break;
        }
        return out;
    }

    /** The teams' names as Yallakora writes them, in the match's own order (home, away); null when it doesn't list the match. */
    static String[] arabicNames(Match m) {
        if (m == null) return null;
        for (Row r : rows) {
            if (!r.site.equals(YALLA) || r.home.isEmpty() || r.away.isEmpty() || !sameMatch(r, m)) continue;
            boolean swapped = !(same(r.home, m.getHome()) || MatchTitles.sameTeam(r.home, m.getHomeEn(), m.getHome()))
                    && (same(r.home, m.getAway()) || MatchTitles.sameTeam(r.home, m.getAwayEn(), m.getAway()));
            return swapped ? new String[] {r.away, r.home} : new String[] {r.home, r.away};
        }
        return null;
    }

    /**
     * A channel name for comparing, whatever the provider decorated it with: no prefix ("8K:", "AR|"), no quality tag, no
     * symbols, and a symbol sitting inside a word is a letter O (providers write "beIN SP⚽RTS 2" and "beIN SP●RTS 2").
     */
    static String hintKey(String name) {
        String n = MatchTitles.channelName(java.text.Normalizer.normalize(name == null ? "" : name, java.text.Normalizer.Form.NFKD));
        StringBuilder b = new StringBuilder();
        int[] cps = n.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            int cp = cps[i];
            if (Character.isLetterOrDigit(cp)) { b.appendCodePoint(Character.toLowerCase(cp)); continue; }
            boolean symbol = Character.getType(cp) == Character.OTHER_SYMBOL || Character.getType(cp) == Character.MATH_SYMBOL;
            if (symbol && i > 0 && i < cps.length - 1 && Character.isLetter(cps[i - 1]) && Character.isLetter(cps[i + 1])) b.append('o');
        }
        return b.toString();
    }
    /** The same without any "o": a last try when a provider's decoration is not a clean O. */
    static String looseKey(String name) { return hintKey(name).replace("o", ""); }

    /** "beIN Sports MENA 4" and "beIN SPORTS 4 HD" are both "beIN SPORTS 4": the subscription's copy is chosen by the caller. */
    static String clean(String raw) {
        String s = raw == null ? "" : raw.replace('\u00a0', ' ').trim();
        s = s.replaceAll("(?i)\\bMENA\\b", " ").replaceAll("(?i)\\b(?:HD|FHD|UHD|4K|RAW|LQ)\\b", " ").replaceAll("\\s{2,}", " ").trim();
        return s;
    }

    private static boolean sameMatch(Row r, Match m) {
        String home = m.getHome(), away = m.getAway();
        if (home == null || away == null || home.isEmpty() || away.isEmpty()) return false;
        if (same(r.home, home) && same(r.away, away)) return true;
        if (same(r.home, away) && same(r.away, home)) return true;
        try { return MatchTitles.sameMatch(r.home + " × " + r.away, m.getHomeEn(), home, m.getAwayEn(), away); } catch (RuntimeException e) { return false; }
    }

    // MARK: team names that two sites spell a little differently (فاروه / فارو, لوكسمبرج / لوكسمبورغ, مالطة / مالطا)

    private static String norm(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\u064b-\\u065f\\u0640]", "").toLowerCase(Locale.ROOT)
                .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي').replace('ئ', 'ي').replace('ؤ', 'و');
        StringBuilder b = new StringBuilder();
        for (String w : t.split("[^\\p{L}\\p{Nd}]+")) {
            if (w.isEmpty()) continue;
            if (w.startsWith("ال") && w.length() > 3) w = w.substring(2);
            b.append(w);
        }
        String joined = b.toString();
        return joined.equals("مقدونياشماليه") ? "مقدونيا" : joined;   // the one name a site shortens by a word
    }
    static boolean same(String a, String b) {
        String x = norm(a), y = norm(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        int limit = Math.max(x.length(), y.length()) < 9 ? 1 : 2;   // سلوفينيا and سلوفاكيا are two teams
        return distance(x, y, limit) <= limit;
    }
    private static int distance(String a, String b, int cap) {
        if (Math.abs(a.length() - b.length()) > cap) return cap + 1;
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    /** Only for the offline test: these rows as they are. */
    static void setRowsForTest(List<Row> list) { rows = new ArrayList<>(list); }

    /** Only for the offline test: the rows as ("site","day","home","away","channel"). */
    static void setRowsForTest(String[][] data) {
        List<Row> list = new ArrayList<>();
        for (String[] r : data) list.add(new Row(r[0], r[1], r[2], r[3], r[4]));
        rows = list;
    }

    /**
     * True when Yallakora's page of [day] has a match on, or one that should have started (within the last 3 hours)
     * still marked as coming: its score and state are then read again every 2 minutes instead of every 30.
     */
    static boolean liveOn(List<Row> list, String day, long now) {
        for (Row r : list) {
            if (!r.site.equals(YALLA) || !r.day.equals(day)) continue;
            if (r.state.equals("now")) return true;
            if (!r.state.equals("future") || r.time.isEmpty()) continue;
            try {
                String t = r.time.length() == 4 ? "0" + r.time : r.time;
                long kickoff = java.time.LocalDate.parse(r.day).atTime(java.time.LocalTime.parse(t))
                    .atZone(java.time.ZoneId.of("Africa/Cairo")).toInstant().toEpochMilli();
                if (kickoff <= now && now < kickoff + 3 * 3600_000L) return true;
            } catch (Exception ignored) { }
        }
        return false;
    }

    // MARK: refreshing (background only)

    /** True while the sites are being read. */
    static boolean busy() { return running.get(); }

    /** True once the sites' answer (or the saved copy of it) is in, and no reading is under way. */
    static boolean ready() { return loaded && !running.get(); }

    /** Asks the sites again when an address is older than 30 minutes. Returns at once; the work happens on its own thread. */
    static void refreshIfStale(Context c) {
        try {
            long now = System.currentTimeMillis();
            if (loaded && now < dueAt) return;
            if (!running.compareAndSet(false, true)) return;
            final Context app = c.getApplicationContext();
            WORKER.execute(() -> {
                try { cycle(app); } catch (Throwable t) { log("channel hints: unexpected " + t.getClass().getSimpleName()); }
                finally { running.set(false); }
            });
        } catch (Throwable ignored) { }
    }

    /** Points the reading at the test's stand-in (only http://10.0.2.2:port); what was read before is dropped. */
    static void useTestBase(Context c, String base) {
        if (base == null || !base.matches("http://10\\.0\\.2\\.2:\\d{2,5}")) return;
        if (base.equals(testBase)) return;
        testBase = base;
        fetched.clear();
        rows = new ArrayList<>();
        loaded = true;   // nothing from the real sites' file
        dueAt = 0;
        try { new File(c.getFilesDir(), FILE).delete(); } catch (Throwable ignored) { }
        log("channel hints: test pages at " + base);
    }

    private static List<String> days() {
        List<String> out = new ArrayList<>();
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Riyadh"));
        for (int i = 0; i < DAYS; i++) {
            out.add(String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return out;
    }

    private static void cycle(Context app) {
        final String base = testBase;   // a cycle reads one place only; if it changes meanwhile, this cycle's answer is dropped
        loadFile(app);
        long now = System.currentTimeMillis();
        List<String> days = days();
        List<String> errors = new ArrayList<>();
        boolean changed = false, asked = false, live = false;
        List<Row> all = new ArrayList<>();
        for (Row r : rows) if (days.contains(r.day)) all.add(r);   // yesterday's rows are dropped
        for (String site : new String[] {YALLA, FILGOAL, KOOORA}) {
            // (Kooora's broadcast schedule is one page, the coming matches of every day it lists: asked once)
            for (String day : site.equals(KOOORA) ? days.subList(0, 1) : days) {
                String key = site + "|" + day;
                Long at = fetched.get(key);
                boolean on = site.equals(YALLA) && liveOn(all, day, now);
                live |= on;
                long ttl = on ? LIVE_TTL : soon && !site.equals(FILGOAL) ? SOON_TTL : TTL;
                if (at != null && now - at < ttl) continue;
                if (asked && testBase == null) { try { Thread.sleep(1000); } catch (InterruptedException e) { return; } }   // one request a second at most
                asked = true;
                fetched.put(key, System.currentTimeMillis());   // a failure waits 30 minutes too
                try {
                    String html = get(url(site, day, base));
                    List<Row> parsed = site.equals(YALLA) ? parseYalla(html, day) : site.equals(FILGOAL) ? parseFilgoal(html, day) : parseKooora(html);
                    if (parsed.isEmpty() && html.contains(site.equals(YALLA) ? "liveScoreMatchId=" : site.equals(FILGOAL) ? "cin_cntnr" : "scheduleGroups")) { errors.add(site + " " + day + ": page not understood"); continue; }
                    all.removeIf(r -> r.site.equals(site) && (site.equals(KOOORA) || r.day.equals(day)));
                    if (site.equals(KOOORA)) parsed.removeIf(r -> !days.contains(r.day));
                    all.addAll(parsed);
                    changed = true;
                    if (site.equals(YALLA) && liveOn(all, day, System.currentTimeMillis())) live = true;
                } catch (Throwable t) {
                    errors.add(site + " " + day + ": " + describe(t));
                }
            }
        }
        if (!java.util.Objects.equals(base, testBase)) { dueAt = 0; return; }
        dueAt = System.currentTimeMillis() + (live ? LIVE_TTL : soon ? SOON_TTL : TTL);
        if (!asked) { loaded = true; return; }   // everything was fresh: nothing was asked
        rows = all;
        loaded = true;
        saveFile(app);
        int withChannel = 0;
        for (Row r : all) if (!r.channel.isEmpty()) withChannel++;
        log("channel hints: " + all.size() + " matches, " + withChannel + " with a channel" + (errors.isEmpty() ? "" : " · errors: " + errors.subList(0, Math.min(4, errors.size()))));
        Runnable r = onChange;
        if (changed && r != null) try { r.run(); } catch (Throwable ignored) { }
    }

    private static String describe(Throwable t) {
        String m = t.getMessage() == null ? "" : t.getMessage();
        if (m.startsWith("HTTP ")) return m;
        return t.getClass().getSimpleName();
    }

    private static void log(String what) {
        try { android.util.Log.i("OUSWIS", what); } catch (Throwable ignored) { }
    }

    // MARK: the two sites

    private static String url(String site, String day, String base) {
        String yalla = "https://www.yallakora.com/match-center", fil = "https://www.filgoal.com/matches/";
        if (base != null) { yalla = base + "/yallakora/match-center"; fil = base + "/filgoal/matches/"; }
        if (site.equals(KOOORA)) return base != null ? base + "/kooora/schedule"
            : "https://www.kooora.com/%D8%A3%D8%AD%D8%AF%D8%A7%D8%AB-%D8%B1%D9%8A%D8%A7%D8%B6%D9%8A%D8%A9/%D9%83%D8%B1%D8%A9-%D8%A7%D9%84%D9%82%D8%AF%D9%85"; // «جدول البث»
        if (site.equals(YALLA)) return yalla + "?date=" + day.substring(5, 7) + "/" + day.substring(8, 10) + "/" + day.substring(0, 4);
        return fil + "?date=" + day;
    }

    private static String get(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36");
        c.setRequestProperty("Accept-Language", "ar,en;q=0.8");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) throw new java.io.IOException("too large");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * Kooora's broadcast schedule («جدول البث»): the page's own data (Next.js, in its __NEXT_DATA__ script) lists every
     * coming match as "A ضد B", its start (UTC) and the platforms that show it. Each becomes a row: its day in Riyadh,
     * the platforms joined by " / ", the start in [Row#time].
     */
    private static final Pattern NEXT_DATA = Pattern.compile("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL);
    static List<Row> parseKooora(String html) {
        List<Row> out = new ArrayList<>();
        Matcher m = NEXT_DATA.matcher(html == null ? "" : html);
        if (!m.find()) return out;
        try {
            JSONObject data = new JSONObject(m.group(1)).getJSONObject("props").getJSONObject("pageProps").getJSONObject("data");
            JSONArray groups = data.optJSONArray("scheduleGroups");
            java.time.ZoneId riyadh = java.time.ZoneId.of("Asia/Riyadh");
            for (int g = 0; groups != null && g < groups.length(); g++) {
                JSONArray events = groups.getJSONObject(g).optJSONArray("events");
                for (int i = 0; events != null && i < events.length(); i++) {
                    JSONObject e = events.getJSONObject(i);
                    String[] teams = e.optString("name").split(" ضد ");
                    String start = e.optString("startDate");
                    JSONArray sch = e.optJSONArray("schedule");
                    if (teams.length != 2 || start.isEmpty() || sch == null) continue;
                    List<String> names = new ArrayList<>();
                    for (int k = 0; k < sch.length(); k++) {
                        String n = sch.getJSONObject(k).optString("name").trim();
                        if (!n.isEmpty() && !names.contains(n)) names.add(n);
                    }
                    if (names.isEmpty()) continue;
                    String day = java.time.Instant.parse(start).atZone(riyadh).toLocalDate().toString();
                    Row r = new Row(KOOORA, day, teams[0].trim(), teams[1].trim(), String.join(" / ", names));
                    r.time = start;
                    JSONObject comp = e.optJSONObject("competition");
                    if (comp != null) r.competition = comp.optString("name");
                    // the two crests, in the name's order (transparent PNGs from the site's image service)
                    JSONArray who = e.optJSONArray("contestants");
                    if (who != null && who.length() == 2) {
                        r.homeLogo = crest(who.optJSONObject(0));
                        r.awayLogo = crest(who.optJSONObject(1));
                    }
                    out.add(r);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String crest(JSONObject c) {
        JSONObject img = c == null ? null : c.optJSONObject("image");
        String u = img == null ? "" : img.optString("url", "");
        return u.startsWith("https://") ? u : "";
    }

    /** Kooora's crests for this match's two teams, in the match's order ({home, away}); null when it doesn't list it. */
    static String[] koooraLogos(Match m) {
        if (m == null) return null;
        for (Row r : rows) {
            if (!r.site.equals(KOOORA) || r.homeLogo.isEmpty() || r.awayLogo.isEmpty() || !sameMatch(r, m)) continue;
            try {
                long at = java.time.Instant.parse(r.time).toEpochMilli();
                if (m.getKickoff() > 0 && Math.abs(at - m.getKickoff()) > 3 * 3600_000L) continue;
            } catch (Exception e) { continue; }
            boolean turned = same(r.home, m.getAway()) || same(r.away, m.getHome());
            return turned ? new String[] {r.awayLogo, r.homeLogo} : new String[] {r.homeLogo, r.awayLogo};
        }
        return null;
    }

    private static final Pattern YALLA_CHANNEL = Pattern.compile("<div class=\"channel[^\"]*\">([^<]*)</div>");
    private static final Pattern P = Pattern.compile("<p>([^<]+)</p>");
    private static final Pattern CARD = Pattern.compile("<div class=\"(\\d+) matchCard[^\"]*\">");
    private static final Pattern H2 = Pattern.compile("<h2>([^<]*)</h2>");
    private static final Pattern HEAD = Pattern.compile("^\"(\\d+)\"\\s+class=\"([^\"]*)\"");
    private static final Pattern TIME = Pattern.compile("class=\"time\">([^<]*)<");
    private static final Pattern SCORE = Pattern.compile("class=\"score\">([^<]*)<");
    private static final Pattern IMG = Pattern.compile("<img src=\"([^\"]+)\"[^>]*?alt=\"([^\"]*)\"");
    static List<Row> parseYalla(String html, String day) {
        List<Row> out = new ArrayList<>();
        // the page is a card per competition (its name in <h2>), each with its matches
        List<Integer> starts = new ArrayList<>();
        Matcher cm = CARD.matcher(html);
        while (cm.find()) starts.add(cm.start());
        if (starts.isEmpty()) starts.add(0);
        for (int c = 0; c < starts.size(); c++) {
            String card = html.substring(starts.get(c), c + 1 < starts.size() ? starts.get(c + 1) : html.length());
            String[] blocks = card.split("liveScoreMatchId=");
            Matcher h2 = H2.matcher(blocks[0]);
            String competition = h2.find() ? unescape(h2.group(1)).replaceAll("\\s+", " ").trim() : "";
            for (int i = 1; i < blocks.length; i++) {
                String b = blocks[i];
                Matcher ch = YALLA_CHANNEL.matcher(b);
                List<String> names = new ArrayList<>();
                Matcher p = P.matcher(b);
                while (p.find() && names.size() < 2) names.add(unescape(p.group(1)).replaceAll("\\s+", " ").trim());
                if (names.size() < 2) continue;
                Row r = new Row(YALLA, day, names.get(0), names.get(1), ch.find() ? unescape(ch.group(1)).trim() : "");
                r.competition = competition;
                Matcher head = HEAD.matcher(b);
                if (head.find()) {
                    r.id = head.group(1);
                    String cls = head.group(2);
                    r.state = cls.contains("now") ? "now" : cls.contains("finish") ? "finish" : "future";
                }
                Matcher t = TIME.matcher(b);
                if (t.find()) r.time = t.group(1).trim();
                Matcher sc = SCORE.matcher(b);
                if (sc.find()) r.homeScore = sc.group(1).trim();
                if (sc.find()) r.awayScore = sc.group(1).trim();
                Matcher img = IMG.matcher(b);
                while (img.find()) {
                    String alt = unescape(img.group(2)).replaceAll("\\s+", " ").trim(), src = logoUrl(img.group(1));
                    if (alt.equals(r.home) && r.homeLogo.isEmpty()) r.homeLogo = src;
                    else if (alt.equals(r.away) && r.awayLogo.isEmpty()) r.awayLogo = src;
                }
                out.add(r);
            }
        }
        return out;
    }

    /** The site writes its logos' paths with backslashes and spaces: a plain address. */
    private static String logoUrl(String src) {
        String u = unescape(src).replace('\\', '/').trim();
        return u.replace(" ", "%20").replace("(", "%28").replace(")", "%29");
    }

    private static final Pattern STRONG = Pattern.compile("<strong>([^<]+)</strong>");
    private static final Pattern FIL_CHANNEL = Pattern.compile("fb_screen\"></use></svg>([^<]*)</span>");
    static List<Row> parseFilgoal(String html, String day) {
        List<Row> out = new ArrayList<>();
        String[] blocks = html.split("<div class=\"cin_cntnr\">");
        for (int i = 1; i < blocks.length; i++) {
            List<String> names = new ArrayList<>();
            Matcher s = STRONG.matcher(blocks[i]);
            while (s.find() && names.size() < 2) names.add(unescape(s.group(1)));
            if (names.size() < 2) continue;
            Matcher ch = FIL_CHANNEL.matcher(blocks[i]);
            out.add(new Row(FILGOAL, day, names.get(0), names.get(1), ch.find() ? unescape(ch.group(1)) : ""));
        }
        return out;
    }

    private static final Pattern ENTITY = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");
    /** The few HTML entities a team name carries (&amp; &quot; &#39; &nbsp; numeric ones); anything else stays as written. */
    static String unescape(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else if (e.equals("amp")) r = "&"; else if (e.equals("quot")) r = "\""; else if (e.equals("apos")) r = "'";
                else if (e.equals("lt")) r = "<"; else if (e.equals("gt")) r = ">"; else if (e.equals("nbsp")) r = " ";
                else r = m.group();
            } catch (RuntimeException bad) { r = m.group(); }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString().trim();
    }

    // MARK: the cache on disk (so a restart does not ask again)

    private static void loadFile(Context app) {
        if (loaded) return;
        try {
            File f = new File(app.getFilesDir(), FILE);
            if (!f.isFile()) return;
            JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            JSONObject at = o.optJSONObject("fetched");
            if (at != null) for (java.util.Iterator<String> it = at.keys(); it.hasNext(); ) { String k = it.next(); fetched.put(k, at.optLong(k)); }
            List<Row> list = new ArrayList<>();
            JSONArray a = o.optJSONArray("rows");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject r = a.getJSONObject(i);
                Row x = new Row(r.optString("s"), r.optString("d"), r.optString("h"), r.optString("a"), r.optString("c"));
                x.id = r.optString("i"); x.competition = r.optString("co"); x.state = r.optString("st"); x.homeScore = r.optString("hs");
                x.awayScore = r.optString("as"); x.time = r.optString("t"); x.homeLogo = r.optString("hl"); x.awayLogo = r.optString("al");
                list.add(x);
            }
            rows = list;
            Runnable r = onChange;
            if (!list.isEmpty() && r != null) try { r.run(); } catch (Throwable ignored) { }
        } catch (Throwable ignored) { }
    }

    private static void saveFile(Context app) {
        try {
            JSONObject o = new JSONObject();
            JSONObject at = new JSONObject();
            for (java.util.Map.Entry<String, Long> e : fetched.entrySet()) at.put(e.getKey(), e.getValue());
            JSONArray a = new JSONArray();
            for (Row r : rows) a.put(new JSONObject().put("s", r.site).put("d", r.day).put("h", r.home).put("a", r.away).put("c", r.channel)
                    .put("i", r.id).put("co", r.competition).put("st", r.state).put("hs", r.homeScore).put("as", r.awayScore)
                    .put("t", r.time).put("hl", r.homeLogo).put("al", r.awayLogo));
            o.put("fetched", at).put("rows", a);
            File f = new File(app.getFilesDir(), FILE), tmp = new File(app.getFilesDir(), FILE + ".tmp");
            Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Throwable ignored) { }
    }
}
