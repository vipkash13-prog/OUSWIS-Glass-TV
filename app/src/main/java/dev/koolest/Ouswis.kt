package dev.koolest

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/*
 * OUSWIS Glass TV additions: prayer times, the Hijri date, upcoming football matches and the Xtream catalogue.
 * Everything here is real data or computed on the TV; nothing is made up. A source that can't be reached
 * leaves its row empty (hidden) rather than showing placeholders.
 */

// ---------------------------------------------------------------- prayer times

/**
 * Umm al-Qura prayer times, computed on the TV from the date and place (the standard astronomical method used by
 * PrayTimes): Fajr at 18.5° below the horizon, Dhuhr at solar noon, Asr when a shadow is its length plus the noon
 * shadow (Shafi'i), Maghrib at sunset, Isha 90 minutes after Maghrib (120 in Ramadan).
 */
internal object PrayerTimes {
    /** The six times in order: Fajr, sunrise, Dhuhr, Asr, Maghrib, Isha. */
    const val COUNT = 6

    private fun rad(d: Double) = d * Math.PI / 180
    private fun deg(r: Double) = r * 180 / Math.PI
    private fun fix(a: Double, b: Double) = ((a % b) + b) % b

    private fun julian(y0: Int, m0: Int, d: Int): Double {
        var y = y0
        var m = m0
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + d + b - 1524.5
    }

    /** The sun's declination and the equation of time (hours) at Julian day [jd]. */
    private fun sun(jd: Double): Pair<Double, Double> {
        val d = jd - 2451545.0
        val g = fix(357.529 + 0.98560028 * d, 360.0)
        val q = fix(280.459 + 0.98564736 * d, 360.0)
        val l = fix(q + 1.915 * sin(rad(g)) + 0.020 * sin(rad(2 * g)), 360.0)
        val e = 23.439 - 0.00000036 * d
        val ra = fix(deg(atan2(cos(rad(e)) * sin(rad(l)), cos(rad(l)))) / 15, 24.0)
        val decl = deg(asin(sin(rad(e)) * sin(rad(l))))
        val eqt = fix(q / 15 - ra + 12, 24.0) - 12
        return decl to eqt
    }

    /**
     * Minutes after local midnight for each of the six times on [date] at [lat], [lon], in a zone [tzHours] ahead of
     * UTC. [ramadan] gives Isha its Ramadan interval.
     */
    fun compute(date: LocalDate, lat: Double, lon: Double, tzHours: Double, ramadan: Boolean): IntArray {
        val jd = julian(date.year, date.monthValue, date.dayOfMonth) - lon / (15 * 24)
        fun noon(t: Double) = fix(12 - sun(jd + t).second, 24.0)
        fun angle(a: Double, t: Double, before: Boolean): Double {
            val decl = sun(jd + t).first
            val c = (-sin(rad(a)) - sin(rad(decl)) * sin(rad(lat))) / (cos(rad(decl)) * cos(rad(lat)))
            val h = deg(acos(c.coerceIn(-1.0, 1.0))) / 15
            return noon(t) + if (before) -h else h
        }
        fun asr(t: Double): Double {
            val decl = sun(jd + t).first
            return angle(-deg(atan(1 / (1 + tan(abs(rad(lat - decl)))))), t, before = false)
        }
        // Two passes: each time is worked out again at its own first estimate, as PrayTimes does.
        var f = 5 / 24.0; var s = 6 / 24.0; var dh = 12 / 24.0; var ar = 13 / 24.0; var mg = 18 / 24.0
        var times = DoubleArray(5)
        repeat(2) {
            times = doubleArrayOf(angle(18.5, f, true), angle(0.833, s, true), noon(dh), asr(ar), angle(0.833, mg, false))
            f = times[0] / 24; s = times[1] / 24; dh = times[2] / 24; ar = times[3] / 24; mg = times[4] / 24
        }
        val shift = tzHours - lon / 15
        val out = IntArray(COUNT)
        for (i in 0 until 5) out[i] = fix(((times[i] + shift) * 60).roundToInt().toDouble(), 1440.0).toInt()
        out[5] = (out[4] + if (ramadan) 120 else 90) % 1440
        return out
    }

    /** Index of the next time after [nowMin] minutes past midnight (sunrise skipped), or -1 when Isha has passed. */
    fun next(times: IntArray, nowMin: Int): Int = (0 until COUNT).firstOrNull { it != 1 && times[it] > nowMin } ?: -1
}

/** Today in the Umm al-Qura calendar (java.time's Hijrah chronology is Umm al-Qura). */
internal fun hijri(date: LocalDate): HijrahDate = HijrahDate.from(date)

internal fun isRamadan(date: LocalDate) = hijri(date).get(ChronoField.MONTH_OF_YEAR) == 9

// ---------------------------------------------------------------- football matches

/** One match from the public scoreboard feed. Names are in Arabic where known, else as the feed gives them. */
internal class Match(
    val key: String, val competition: String, val home: String, val away: String,
    val homeLogo: String, val awayLogo: String, val kickoff: Long, val state: String,
    val homeScore: String, val awayScore: String,
    /** The teams' English names (what programme guides use) and the channels the feed says carry it. */
    val homeEn: String = "", val awayEn: String = "", val broadcasts: List<String> = emptyList(),
)

/**
 * Upcoming and live football from ESPN's public scoreboard feed (keyless; the same source as OUSWIS TV's matches).
 * Competitions load in parallel, and one that fails never blocks the others.
 */
internal object Matches {
    val LEAGUES = listOf(
        "ksa.1", "ksa.kings.cup", "afc.champions", "afc.cup", "fifa.world", "fifa.worldq.afc", "fifa.friendly",
        "uefa.champions", "uefa.europa", "eng.1", "esp.1", "ita.1", "ger.1", "fra.1",
    )
    private val COMPETITIONS = mapOf(
        "Saudi Pro League" to "دوري روشن السعودي", "Saudi Kings Cup" to "كأس الملك", "King's Cup" to "كأس الملك",
        "AFC Champions League Elite" to "دوري أبطال آسيا للنخبة", "AFC Champions League" to "دوري أبطال آسيا",
        "AFC Champions League Two" to "دوري أبطال آسيا 2", "FIFA World Cup" to "كأس العالم",
        "UEFA Champions League" to "دوري أبطال أوروبا", "UEFA Europa League" to "الدوري الأوروبي",
        "English Premier League" to "الدوري الإنجليزي الممتاز", "Spanish LALIGA" to "الدوري الإسباني",
        "Italian Serie A" to "الدوري الإيطالي", "German Bundesliga" to "الدوري الألماني", "French Ligue 1" to "الدوري الفرنسي",
        "International Friendly" to "مباراة ودية دولية",
    )
    private val TEAMS = mapOf(
        "Al Hilal" to "الهلال", "Al Nassr" to "النصر", "Al Ittihad" to "الاتحاد", "Al Ahli" to "الأهلي", "Al-Ahli" to "الأهلي",
        "Al Shabab" to "الشباب", "Al Ettifaq" to "الاتفاق", "Al Fateh" to "الفتح", "Al Taawoun" to "التعاون", "Al Raed" to "الرائد",
        "Al Fayha" to "الفيحاء", "Al Khaleej" to "الخليج", "Damac" to "ضمك", "Al Riyadh" to "الرياض", "Al Qadsiah" to "القادسية",
        "Al Okhdood" to "الأخدود", "Al Kholood" to "الخلود", "Al Orobah" to "العروبة", "Al Wehda" to "الوحدة", "Neom" to "نيوم",
        "Al Hazem" to "الحزم", "Al Najma" to "النجمة",
        "Real Madrid" to "ريال مدريد", "Barcelona" to "برشلونة", "Atletico Madrid" to "أتلتيكو مدريد", "Sevilla" to "إشبيلية",
        "Manchester City" to "مانشستر سيتي", "Manchester United" to "مانشستر يونايتد", "Liverpool" to "ليفربول", "Arsenal" to "آرسنال",
        "Chelsea" to "تشيلسي", "Tottenham Hotspur" to "توتنهام", "Newcastle United" to "نيوكاسل", "Bayern Munich" to "بايرن ميونخ",
        "Borussia Dortmund" to "دورتموند", "Paris Saint-Germain" to "باريس سان جيرمان", "Juventus" to "يوفنتوس", "Internazionale" to "إنتر ميلان",
        "Inter Milan" to "إنتر ميلان", "AC Milan" to "ميلان", "Napoli" to "نابولي", "Roma" to "روما", "Benfica" to "بنفيكا", "Porto" to "بورتو",
        "Al Sadd" to "السد", "Al Ain" to "العين", "Saudi Arabia" to "السعودية",
    )

    private fun arabicCompetition(raw: String): String {
        val name = raw.replace(Regex("^\\d{4}(-\\d{2,4})?\\s+"), "").trim()
        COMPETITIONS.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.let { return it.value }
        if (name.startsWith("FIFA World Cup")) return "تصفيات كأس العالم"
        return name
    }

    /** Why the last load found nothing, as "league: error" (shown on the card when every competition failed). */
    @Volatile var lastError = ""

    /**
     * One competition's scoreboard for a month ("YYYYMM"), as OUSWIS TV asks for it on the same TV (a day range
     * answered HTTP 400; Koolest's 5-second read timed out on the month).
     */
    private fun scoreboard(league: String, month: String): JSONObject {
        val url = "https://site.api.espn.com/apis/site/v2/sports/soccer/$league/scoreboard?dates=$month&limit=1000"
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "OUSWIS-Glass-TV/1.0 (Android)")
        }
        try {
            val code = c.responseCode
            if (code != 200) throw java.io.IOException("HTTP $code")
            return JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
        } finally {
            c.disconnect()
        }
    }

    /** Live matches and the next 7 days', soonest first, at most [limit]; null if no competition answered. */
    fun load(arabic: Boolean, limit: Int = 30, now: Long = System.currentTimeMillis()): List<Match>? {
        val today = LocalDate.now(ZoneId.systemDefault())
        val errors = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val jobs = LEAGUES.map { league ->
                pool.submit(Callable<List<Match>?> {
                    try {
                        listOf(today, today.plusDays(7)).map { String.format(Locale.US, "%04d%02d", it.year, it.monthValue) } // Latin digits: an Arabic TV wrote ٢٠٢٦١٢ (HTTP 400).distinct()
                            .flatMap { month -> parse(scoreboard(league, month), league, arabic, now) }
                    } catch (e: Throwable) {
                        android.util.Log.w("OUSWIS", "matches $league: $e")
                        errors += "$league: ${e.javaClass.simpleName}${e.message?.let { ": " + it.take(60) }.orEmpty()}"
                        null
                    }
                })
            }
            val results = jobs.map { try { it.get(40, TimeUnit.SECONDS) } catch (e: Exception) { errors += "timeout: $e"; null } }
            lastError = if (results.all { it == null }) errors.firstOrNull().orEmpty() else ""
            if (results.all { it == null }) return null // no competition answered: a failure, not an empty schedule
            return results.filterNotNull().flatten().distinctBy { it.key }.sortedBy { it.kickoff }.take(limit)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun parse(root: JSONObject, league: String, arabic: Boolean, now: Long): List<Match> {
        val out = ArrayList<Match>()
        val first = root.optJSONArray("leagues")?.optJSONObject(0)
        val compRaw = first?.optString("name", league) ?: league
        val competition = if (arabic) arabicCompetition(compRaw) else compRaw
        val events = root.optJSONArray("events") ?: return out
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val comp = e.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val state = e.optJSONObject("status")?.optJSONObject("type")?.optString("state") ?: continue
            val kickoff = try { OffsetDateTime.parse(e.optString("date")).toInstant().toEpochMilli() } catch (x: Exception) { continue }
            // Live now, or starting within the next week.
            val wanted = state == "in" || state == "pre" && kickoff >= now - 15 * 60_000L && kickoff < now + 7 * 24 * 3600_000L
            if (!wanted) continue
            val teams = comp.optJSONArray("competitors") ?: continue
            var home: JSONObject? = null
            var away: JSONObject? = null
            for (k in 0 until teams.length()) teams.optJSONObject(k)?.let { if (it.optString("homeAway") == "home") home = it else away = it }
            val h = home ?: continue
            val a = away ?: continue
            fun name(t: JSONObject) = t.optJSONObject("team")?.optString("displayName").orEmpty().let { if (arabic) TEAMS[it] ?: it else it }
            fun logo(t: JSONObject) = t.optJSONObject("team")?.let { team ->
                team.optString("logo").ifEmpty { team.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty() }
            }.orEmpty()
            if (name(h).isEmpty() || name(a).isEmpty()) continue
            fun english(t: JSONObject) = t.optJSONObject("team")?.optString("displayName").orEmpty()
            val casts = ArrayList<String>()
            comp.optJSONArray("broadcasts")?.let { b ->
                for (q in 0 until b.length()) b.optJSONObject(q)?.optJSONArray("names")?.let { n -> for (z in 0 until n.length()) n.optString(z).takeIf { it.isNotBlank() }?.let(casts::add) }
            }
            out += Match("$league:${e.optString("id")}", competition, name(h), name(a), logo(h), logo(a), kickoff, state,
                if (state == "pre") "" else h.optString("score"), if (state == "pre") "" else a.optString("score"),
                english(h), english(a), casts.distinct())
        }
        return out
    }
}

// ---------------------------------------------------------------- Xtream catalogue

/** Panel titles carry tags ("FR - ", "AR-SUBS - ", "|NF|", "(IT)"): shown without them; Arabic ones ranked first. */
internal object Titles {
    // Language codes and quality tags only, so real words ("NCIS - Origins", "الهيبة - العودة") are kept.
    private const val TAG = "(?:[A-Z]{2,3}|4K|8K|UHD|FHD|HD|VIP|NEW|MULTI)(?:[-_ ]?(?:SUBS?|DUB|MULTI|4K|HD))?"
    // a single capital letter as a tag ("S - ", "M | ") only with spaces round its mark, so "X-Men" keeps its name
    private val LEAD = Regex("^(?:\\s*(?:[\\[|(]\\s*$TAG\\s*[\\]|)]\\s*[-–:|•]?|$TAG\\s*[-–:|•]|[A-Z]\\s+[-–|•]\\s))+\\s*")
    private val TRAIL = Regex("(?:\\s*\\((?:[A-Z]{2,3}|\\d{4})\\))+\\s*$")
    private val ARABIC_LETTERS = Regex("[\\u0600-\\u06FF]")
    private val AR_TAG = Regex("^\\s*[\\[|(]?\\s*(?:AR|ARA|ARB|ARAB|ARABIC)\\s*[\\]|)]?\\s*[-–:|•]|عربي|مدبلج", RegexOption.IGNORE_CASE)
    private val AR_SUBS = Regex("^\\s*[\\[|(]?\\s*AR[-_ ]?SUBS?\\b|مترجم", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String {
        val out = TRAIL.replace(LEAD.replace(raw, ""), "").trim()
        return out.ifEmpty { raw.trim() }
    }

    fun hasArabic(name: String) = ARABIC_LETTERS.containsMatchIn(name)

    /**
     * A Persian title (the panel names some works only in Persian, «حلزون سفید»): letters Arabic doesn't use
     * (پ چ ژ گ ک ی) or a FA/IR tag. The home leaves these out (the viewer's choice).
     */
    fun isPersian(name: String) = PERSIAN_LETTERS.containsMatchIn(name) || Regex("^\\s*\\[?(FA|IR|PER)\\]?\\s*[|:\\-]").containsMatchIn(name)
    private val PERSIAN_LETTERS = Regex("[\\u067E\\u0686\\u0698\\u06AF\\u06A9\\u06CC]")

    /**
     * A work's Arabic name when its title carries one beside a Latin one («جک و لو: ... Jack And Lou: ... (2025)» is
     * «جک و لو: ...»): the longest run of words in Arabic script. Otherwise the title as it is.
     */
    fun arabicName(name: String): String {
        if (!hasArabic(name) || !Regex("[A-Za-z]{2}").containsMatchIn(name)) return name
        var best = ""
        var run = ArrayList<String>()
        fun close() {
            val t = run.joinToString(" ").trim().trimEnd(':', '-', '|', '–', '—', '.', '،', ' ').trim()
            if (hasArabic(t) && t.length > best.length) best = t
            run = ArrayList()
        }
        for (w in name.split(Regex("\\s+"))) {
            if (hasArabic(w) || (run.isNotEmpty() && !Regex("[A-Za-z]").containsMatchIn(w))) run += w else close()
        }
        close()
        return best.ifEmpty { name }
    }

    /** One key per work, whatever copy or tag: its Latin name without the year (or the Arabic one when it has no Latin). */
    fun workKey(name: String): String {
        val n = name.lowercase(java.util.Locale.ROOT).replace(Regex("\\(?\\b(19|20)\\d{2}\\b\\)?"), " ")
        val latin = n.filter { it in 'a'..'z' || it in '0'..'9' }
        return if (latin.length >= 4) latin else n.filter { it.isLetterOrDigit() }
    }

    fun arabicCategory(name: String) = ARABIC_LETTERS.containsMatchIn(name) || Regex("(?i)\\barab(ic)?\\b|^\\s*AR\\b").containsMatchIn(name)

    /** 2: Arabic (Arabic title, AR tag, or Arabic category); 1: Arabic subtitles; 0: the rest. */
    fun arabicRank(raw: String, arabicCategory: Boolean): Int = when {
        AR_SUBS.containsMatchIn(raw) -> if (ARABIC_LETTERS.containsMatchIn(clean(raw))) 2 else 1
        ARABIC_LETTERS.containsMatchIn(raw) || AR_TAG.containsMatchIn(raw) || arabicCategory -> 2
        else -> 0
    }
}

/** The person's own Xtream Codes account, entered in settings. */
internal class XtreamAccount(server: String, val user: String, val pass: String) {
    /** "http://host:port", without a trailing slash; http:// is added when no scheme was typed. */
    val server = server.trim().trimEnd('/').let { if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it" }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun api(action: String = "", extra: String = "") =
        "$server/player_api.php?username=${enc(user)}&password=${enc(pass)}" + (if (action.isEmpty()) "" else "&action=$action") + extra
    fun movieUrl(id: String, ext: String) = "$server/movie/$user/$pass/$id.${ext.ifEmpty { "mp4" }}"
    fun liveUrl(id: String) = "$server/live/$user/$pass/$id.ts"
    fun episodeUrl(id: String, ext: String) = "$server/series/$user/$pass/$id.${ext.ifEmpty { "mp4" }}"
}

/** A film or series in the catalogue: [id] is the stream or series id, [ext] the film's container. */
internal class XItem(val id: String, val name: String, val image: String, val rating: String, val year: String, val ext: String, val plot: String, val time: Long,
                     val backdrop: String = "", val series: Boolean = false)

internal class XEpisode(val id: String, val season: Int, val number: Int, val title: String, val ext: String)

internal object Xtream {
    /** Category names that are never shown (adult content stays hidden for good). */
    private val ADULT = Regex("(?i)adult|xxx|\\+ ?18|18 ?\\+|porn|للكبار|إباحي")

    private fun open(url: String): InputStream = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 30000
        setRequestProperty("User-Agent", "OUSWIS-Glass-TV")
    }.inputStream

    private fun json(url: String) = JSONObject(open(url).use { it.readBytes().decodeToString() })

    /** Whether the account signs in (the panel answers user_info.auth = 1). */
    /**
     * Signs in once, within [limitMs] all told: null when the panel accepts the account, else why not, in plain words
     * (the error itself: no answer in time, the server not found, its HTTP code, or the name or password refused).
     */
    fun checkWhy(a: XtreamAccount, limitMs: Int = 15000): String? = try {
        val c = (URL(a.api()).openConnection() as HttpURLConnection).apply {
            connectTimeout = limitMs; readTimeout = limitMs; setRequestProperty("User-Agent", "OUSWIS-Glass-TV")
        }
        val code = c.responseCode
        if (code != 200) "HTTP $code" else {
            val info = JSONObject(c.inputStream.use { it.readBytes().decodeToString() }).optJSONObject("user_info")
            if (info?.optInt("auth", 0) == 1) null else "auth=0"
        }
    } catch (e: java.net.SocketTimeoutException) { "timeout"
    } catch (e: java.net.UnknownHostException) { "host: ${e.message ?: ""}"
    } catch (e: java.net.MalformedURLException) { "url"
    } catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message ?: ""}".take(120) }

    fun check(a: XtreamAccount): Boolean = try {
        json(a.api()).optJSONObject("user_info")?.optInt("auth", 0) == 1
    } catch (e: Exception) {
        false
    }

    /** Category ids that are adult (left out) and that are Arabic (shown first), for [kind] "vod" or "series". */
    private fun categories(a: XtreamAccount, kind: String): Pair<Set<String>, Set<String>> = try {
        val hidden = HashSet<String>()
        val arabic = HashSet<String>()
        JsonReader(InputStreamReader(open(a.api("get_${kind}_categories")), Charsets.UTF_8)).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                var id = ""
                var name = ""
                r.beginObject()
                while (r.hasNext()) when (r.nextName()) {
                    "category_id" -> id = r.text()
                    "category_name" -> name = r.text()
                    else -> r.skipValue()
                }
                r.endObject()
                if (ADULT.containsMatchIn(name)) hidden += id
                else if (Titles.arabicCategory(name)) arabic += id
            }
            r.endArray()
        }
        hidden to arabic
    } catch (e: Exception) {
        emptySet<String>() to emptySet()
    }

    /**
     * The [limit] newest films ([series] false) or series, read as a stream so a catalogue of tens of thousands
     * never sits in memory at once. Adult categories and titles are left out.
     */
    /** A title's wide backdrop from its own page in the panel (get_vod_info / get_series_info), "" when it has none. */
    fun backdrop(a: XtreamAccount, id: String, series: Boolean): String {
        val text = open(a.api(if (series) "get_series_info" else "get_vod_info", (if (series) "&series_id=" else "&vod_id=") + id)).use { it.readBytes().decodeToString() }
        val info = (try { org.json.JSONObject(text) } catch (e: Exception) { return "" }).optJSONObject("info") ?: return ""
        val arr = info.optJSONArray("backdrop_path")
        val first = if (arr != null && arr.length() > 0) arr.optString(0) else info.optString("backdrop_path")
        return first.takeIf { it.startsWith("http") }.orEmpty()
    }

    /**
     * The newest [limit] titles of a kind, Arabic first; with [random] > 0, as many more drawn at random from the whole
     * subscription (Arabic first, never one already in the list), taking turns with the newest, so the home shows other
     * works at every refresh ([seed]: the draw).
     */
    fun newest(a: XtreamAccount, series: Boolean, limit: Int = 20, random: Int = 0, seed: Long = 0L): List<XItem> {
        val (hidden, arabicCats) = categories(a, if (series) "series" else "vod")
        val rnd = java.util.Random(seed)
        val pool = List(3) { ArrayList<XItem>(random) } // a fair draw of [random] from each kind as the list goes by
        val seen = IntArray(3)
        // The newest [limit] of each kind: Arabic (name, tag or category), Arabic-subtitled, and the rest; Arabic first.
        val best = List(3) { java.util.PriorityQueue<XItem>(limit + 1, compareBy<XItem> { it.time }) }
        JsonReader(InputStreamReader(open(a.api(if (series) "get_series" else "get_vod_streams")), Charsets.UTF_8)).use { r ->
            if (r.peek() != JsonToken.BEGIN_ARRAY) return emptyList()
            r.beginArray()
            while (r.hasNext()) {
                val f = HashMap<String, String>()
                r.beginObject()
                while (r.hasNext()) {
                    val k = r.nextName()
                    if (k == "backdrop_path") { f[k] = r.firstText(); continue }
                    when (k) {
                        "stream_id", "series_id", "name", "stream_icon", "cover", "rating", "added", "last_modified",
                        "container_extension", "category_id", "plot", "releaseDate", "release_date", "year" -> f[k] = r.text()
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                val raw = f["name"].orEmpty().trim()
                if (raw.isEmpty() || f["category_id"] in hidden || ADULT.containsMatchIn(raw)) continue
                val name = Titles.clean(raw)
                val item = XItem(
                    id = (if (series) f["series_id"] else f["stream_id"]).orEmpty(),
                    name = name,
                    image = (if (series) f["cover"] else f["stream_icon"]).orEmpty(),
                    rating = f["rating"].orEmpty().takeIf { it.toDoubleOrNull()?.let { v -> v > 0 } == true }.orEmpty(),
                    year = (f["year"] ?: f["releaseDate"] ?: f["release_date"]).orEmpty().take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty(),
                    ext = f["container_extension"].orEmpty(),
                    plot = f["plot"].orEmpty(),
                    time = (if (series) f["last_modified"] else f["added"])?.toLongOrNull() ?: 0L,
                    backdrop = f["backdrop_path"].orEmpty(),
                    series = series,
                )
                if (item.id.isEmpty()) continue
                val rank = Titles.arabicRank(raw, f["category_id"] in arabicCats)
                best[rank] += item
                if (best[rank].size > limit) best[rank].poll()
                if (random > 0 && !Titles.isPersian(raw)) { // (Persian titles never show on the home)
                    seen[rank]++
                    if (pool[rank].size < random) pool[rank] += item
                    else rnd.nextInt(seen[rank]).let { j -> if (j < random) pool[rank][j] = item }
                }
            }
            r.endArray()
        }
        val fresh = best.reversed().flatMap { q -> q.sortedByDescending { it.time } }.take(limit)
        if (random <= 0) return fresh
        val have = fresh.map { it.id }.toHashSet()
        val drawn = pool.reversed().flatMap { it.shuffled(rnd) }.filter { have.add(it.id) }.take(random)
        val out = ArrayList<XItem>(fresh.size + drawn.size)
        for (i in 0 until maxOf(fresh.size, drawn.size)) { fresh.getOrNull(i)?.let(out::add); drawn.getOrNull(i)?.let(out::add) }
        return out
    }

    /** A series' episodes, season by season. */
    fun episodes(a: XtreamAccount, seriesId: String): List<XEpisode> {
        val root = json(a.api("get_series_info", "&series_id=" + URLEncoder.encode(seriesId, "UTF-8")))
        val eps = root.optJSONObject("episodes") ?: return emptyList()
        val out = ArrayList<XEpisode>()
        for (season in eps.keys()) {
            val list = eps.optJSONArray(season) ?: continue
            for (i in 0 until list.length()) {
                val e = list.optJSONObject(i) ?: continue
                out += XEpisode(e.optString("id"), e.optString("season", season).toIntOrNull() ?: season.toIntOrNull() ?: 0,
                    e.optString("episode_num").toIntOrNull() ?: (i + 1), e.optString("title"), e.optString("container_extension"))
            }
        }
        return out.filter { it.id.isNotEmpty() }.sortedWith(compareBy({ it.season }, { it.number }))
    }

    /** A string, or the first string of an array (Xtream lists backdrops as an array of addresses). */
    private fun JsonReader.firstText(): String {
        if (peek() != JsonToken.BEGIN_ARRAY) return text()
        var first = ""
        beginArray()
        while (hasNext()) { val t = text(); if (first.isEmpty()) first = t }
        endArray()
        return first
    }

    /** Any JSON value as text: Xtream panels send the same field as a number on one server and a string on another. */
    private fun JsonReader.text(): String = when (peek()) {
        JsonToken.NULL -> { nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> { skipValue(); "" }
    }
}
