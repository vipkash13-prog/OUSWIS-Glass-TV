package dev.koolest

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A live channel of the viewer's Xtream subscription. */
internal class LiveChannel(val id: String, val name: String, val category: String) {
    fun save() = "$id|$name"
    companion object {
        fun from(s: String?): LiveChannel? = s?.takeIf { '|' in it }?.let { LiveChannel(it.substringBefore('|'), it.substringAfter('|'), "") }
    }
}

internal class Programme(val title: String, val start: Long, val end: Long)

/**
 * Pure rules for linking a match to a channel (after OUSWIS TV's MatchChannels and Titles), kept apart from the
 * network so they can be tested on their own.
 */
internal object LiveMatch {
    private val RERUN = Regex("(?i)\\b(replay|replays|rerun|re-run|highlights|re-live|repeat|classic|classics|stories|story|recap)\\b|إعادة|اعادة|ملخص|كلاسيك|قصص|\\(r\\)")
    private val PREFIX = Regex("^\\s*(?:[A-Za-z]{2,3}|\\d{1,2}[Kk])\\s*[|:]\\s*")
    private val QUALITY_TAGS = Regex("(?i)[\\[(]?\\b(?:h\\.?265|hevc|x265|4k|uhd|fhd|hd|sd|raw|lq|1080p?|720p?)\\b[\\])]?")
    private val BAD_QUALITY = Regex("(?i)(4k|uhd|2160|h\\.?265|hevc|x265|\\b(?:raw|lq)\\b)")
    private val GOOD_QUALITY = Regex("(?i)\\b(fhd|hd|1080p?|720p?)\\b")
    private val FOREIGN = Regex("^\\s*(?!AR\\b)[A-Za-z]{2,3}\\s*[|:]")
    val ADULT = Regex("(?i)adult|xxx|\\+ ?18|18 ?\\+|porn|\\bsex|للكبار|إباحي")

    /** 0 for beIN / SSC / Arab sports channels, 1 for other sports names, 2 for the rest. */
    fun sportRank(name: String): Int {
        val n = name.lowercase(Locale.ROOT)
        if ("bein" in n || "be in" in n || "ssc" in n || "بي ان" in n || "بين" in n || "الكاس" in n || "thmanyah" in n || "ثمانية" in n) return 0
        if ("sport" in n || "سبورت" in n || "رياض" in n || "match" in n || "dazn" in n || "arena" in n || "ad sports" in n || "abu dhabi" in n) return 1
        return 2
    }

    fun sportCategory(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return "sport" in n || "ssc" in n || "bein" in n || "رياض" in n || "بي ان" in n || "مباريات" in n || "dazn" in n || "thmanyah" in n || "ثمانية" in n
    }

    /** Lower is better: HD or FHD, then unmarked, then SD; 4K and H.265 last. */
    fun quality(name: String) = when {
        BAD_QUALITY.containsMatchIn(name) -> 3
        GOOD_QUALITY.containsMatchIn(name) -> 0
        Regex("(?i)\\bsd\\b").containsMatchIn(name) -> 2
        else -> 1
    }

    /** One channel however many copies: "FR| beIN SPORTS 1 HD (H.265)" and "beIN SPORTS 1" are both "bein sports 1". */
    fun key(name: String) = QUALITY_TAGS.replace(PREFIX.replace(name, ""), " ").lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** A channel's name for the list, without the "FR|" prefix and quality tags. */
    fun shown(name: String) = QUALITY_TAGS.replace(PREFIX.replace(name, ""), "").replace(Regex("[()\\[\\]]"), "").replace(Regex("\\s+"), " ").trim().ifEmpty { name }

    private fun number(name: String) = Regex("\\d+").find(key(name))?.value?.toIntOrNull() ?: 999

    /** Arabic before foreign ("FR| ..."), then the better copy, then the channel number. */
    fun rank(name: String) = (if (FOREIGN.containsMatchIn(name)) 10_000_000 else 0) + quality(name) * 1_000_000 + number(name) * 1000

    /** The best copy of each channel among [all] for the channels in [hits], ranked. */
    fun dedupe(hits: List<LiveChannel>, all: List<LiveChannel>): List<LiveChannel> {
        val byKey = all.groupBy { key(it.name) }
        val out = LinkedHashMap<String, LiveChannel>()
        for (h in hits) {
            val k = key(h.name)
            if (k in out) continue
            out[k] = (byKey[k] ?: listOf(h)).minByOrNull { quality(it.name) * 10 + (if (FOREIGN.containsMatchIn(it.name)) 1 else 0) } ?: h
        }
        return out.values.sortedBy { rank(it.name) }
    }

    private fun norm(s: String) = " " + s.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        .split(' ').filter { it.isNotEmpty() && it != "al" && it != "fc" && it != "sc" && it != "cf" && it != "afc" && it != "club" }.joinToString(" ") + " "

    /** The title names this team, by its English or Arabic name, as whole words. */
    fun mentions(title: String, vararg names: String): Boolean {
        val t = norm(title)
        return names.any { n -> norm(n).let { it.trim().length >= 3 && t.contains(it) } }
    }

    fun sameMatch(title: String, homeEn: String, homeAr: String, awayEn: String, awayAr: String) =
        mentions(title, homeEn, homeAr) && mentions(title, awayEn, awayAr)

    fun isRerun(title: String) = RERUN.containsMatchIn(title)

    /** A guide programme that covers this kickoff and names both teams. */
    fun carries(p: Programme, kickoff: Long, now: Long, homeEn: String, homeAr: String, awayEn: String, awayAr: String): Boolean {
        if (p.end < now) return false
        if (kickoff > 0 && (p.start > kickoff + 30 * 60_000L || p.end <= kickoff || p.start < kickoff - 4 * 3600_000L)) return false
        return !isRerun(p.title) && sameMatch(p.title, homeEn, homeAr, awayEn, awayAr)
    }

    /** Channels whose name holds a broadcaster the feed names ("beIN SPORTS" → every beIN SPORTS channel). */
    fun byBroadcast(broadcasts: List<String>, all: List<LiveChannel>): List<LiveChannel> {
        val wanted = broadcasts.map { key(it).replace(" ", "") }.filter { it.length >= 3 }
        if (wanted.isEmpty()) return emptyList()
        return all.filter { ch -> key(ch.name).replace(" ", "").let { k -> wanted.any { k.contains(it) } } }
    }

    private val COUNTRY = Regex("^\\s*(?!(?:AR|ARB|ARABIC)\\b)[A-Za-z]{2,3}\\s*[|:(\\-]")
    private val ARABIC_LETTERS = Regex("[\\u0600-\\u06FF]")
    fun bein(name: String) = name.lowercase(Locale.ROOT).let { "bein" in it || "be in" in it || "بي ان" in it || "بي إن" in it }

    /** An Arabic channel: no foreign country prefix ("US (", "FR|", "UK:"), and an Arab network (beIN, SSC, Alkass, Thmanyah) or Arabic letters in its name. */
    fun arabic(name: String) = !COUNTRY.containsMatchIn(name) && (sportRank(name) == 0 || ARABIC_LETTERS.containsMatchIn(name))

    /** The beIN SPORTS channels (one entry per channel, Arabic copies first) for the viewer to choose from. */
    fun beinChoice(all: List<LiveChannel>): List<LiveChannel> {
        val ar = all.filter { bein(it.name) && arabic(it.name) }
        return dedupe(ar.ifEmpty { all.filter { bein(it.name) } }, all.filter { bein(it.name) })
    }

    /** Guide titles are Base64 on most panels; plain text on others. */
    fun decode(s: String): String = try {
        val b = java.util.Base64.getDecoder().decode(s.trim())
        val t = String(b, Charsets.UTF_8)
        if (t.isNotEmpty() && t.none { it == '�' } && t.all { !it.isISOControl() || it == '\n' }) t else s
    } catch (e: IllegalArgumentException) {
        s
    }
}

/**
 * The sports channels of the viewer's Xtream subscription and their guides, read in the background (never on the
 * screen's thread) and kept in memory: channels for 6 hours, guides for 3. Adult categories and names are never read.
 */
internal object LiveTv {
    @Volatile var channels: List<LiveChannel> = emptyList()
    @Volatile private var channelsFor = ""
    @Volatile private var channelsAt = 0L
    private val guides = ConcurrentHashMap<String, List<Programme>>()
    @Volatile private var guidesFor = ""
    @Volatile private var guidesAt = 0L
    private val lock = Any()
    private const val GUIDE_CAP = 200

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 30000
        setRequestProperty("User-Agent", "OUSWIS-Glass-TV")
    }.inputStream

    private fun JsonReader.text(): String = when (peek()) {
        JsonToken.NULL -> { nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> { skipValue(); "" }
    }

    /** The sports channels, beIN and SSC first (blocking; call off the main thread). */
    fun load(a: XtreamAccount) {
        synchronized(lock) {
            val who = a.server + "|" + a.user
            if (who == channelsFor && System.currentTimeMillis() - channelsAt < 6 * 3600_000L && channels.isNotEmpty()) return
            val sports = HashSet<String>()
            val adult = HashSet<String>()
            JsonReader(InputStreamReader(open(a.api("get_live_categories")), Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""; var name = ""
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) { "category_id" -> id = r.text(); "category_name" -> name = r.text(); else -> r.skipValue() }
                    r.endObject()
                    if (LiveMatch.ADULT.containsMatchIn(name)) adult += id else if (LiveMatch.sportCategory(name)) sports += id
                }
                r.endArray()
            }
            val out = ArrayList<LiveChannel>()
            JsonReader(InputStreamReader(open(a.api("get_live_streams")), Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""; var name = ""; var cat = ""
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) { "stream_id" -> id = r.text(); "name" -> name = r.text(); "category_id" -> cat = r.text(); else -> r.skipValue() }
                    r.endObject()
                    if (id.isEmpty() || name.isBlank() || cat in adult || LiveMatch.ADULT.containsMatchIn(name)) continue // adult: never
                    if (cat in sports || LiveMatch.sportRank(name) < 2) out += LiveChannel(id, name.trim(), cat)
                }
                r.endArray()
            }
            channels = out.sortedWith(compareBy({ LiveMatch.sportRank(it.name) }, { LiveMatch.rank(it.name) }))
            channelsFor = who
            channelsAt = System.currentTimeMillis()
            android.util.Log.i("OUSWIS", "live: ${channels.size} sports channels")
        }
    }

    /** The next programmes of the sports channels (four requests at a time, at most [GUIDE_CAP] channels). */
    fun scan(a: XtreamAccount) {
        val who = a.server + "|" + a.user
        if (who == guidesFor && System.currentTimeMillis() - guidesAt < 3 * 3600_000L) return
        val list = channels.filter { LiveMatch.sportRank(it.name) < 2 }.take(GUIDE_CAP)
        val pool = Executors.newFixedThreadPool(4)
        val fresh = ConcurrentHashMap<String, List<Programme>>()
        try {
            list.map { ch ->
                pool.submit {
                    try {
                        val root = JSONObject(open(a.api("get_short_epg", "&stream_id=${ch.id}&limit=12")).use { it.readBytes().decodeToString() })
                        val items = root.optJSONArray("epg_listings") ?: return@submit
                        val ps = ArrayList<Programme>()
                        for (i in 0 until items.length()) {
                            val o = items.optJSONObject(i) ?: continue
                            val start = o.optString("start_timestamp").toLongOrNull()?.times(1000) ?: continue
                            val end = o.optString("stop_timestamp").toLongOrNull()?.times(1000) ?: continue
                            ps += Programme(LiveMatch.decode(o.optString("title")), start, end)
                        }
                        fresh[ch.id] = ps
                    } catch (e: Exception) { }
                }
            }.forEach { try { it.get(30, TimeUnit.SECONDS) } catch (e: Exception) { } }
        } finally {
            pool.shutdownNow()
        }
        guides.clear(); guides.putAll(fresh)
        guidesFor = who
        guidesAt = System.currentTimeMillis()
        android.util.Log.i("OUSWIS", "live: guides of ${fresh.size} channels")
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("ouswis-live", Context.MODE_PRIVATE)

    /** Remembers the viewer's pick for this match and for its competition. */
    fun remember(c: Context, m: Match, ch: LiveChannel) {
        prefs(c).edit().putString("m:" + m.key, ch.save()).putString("l:" + m.competition, ch.save()).apply()
    }

    class Options(val channels: List<LiveChannel>, val source: String, val sure: Boolean)

    /**
     * The channels for [m], best first: the viewer's pick for this match; else the guide (both teams named at the
     * kickoff); else what the feed says carries it; else the pick for its competition. [sure] only for those. With
     * none, every sports channel, for the viewer to choose.
     */
    fun options(c: Context, m: Match): Options {
        val all = channels
        LiveChannel.from(prefs(c).getString("m:" + m.key, null))?.let { p -> all.firstOrNull { it.id == p.id }?.let { return Options(listOf(it), "pick", true) } }
        val now = System.currentTimeMillis()
        // Only the beIN SPORTS channels that carry the match are offered.
        val guided = all.filter { ch -> LiveMatch.bein(ch.name) && guides[ch.id]?.any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) } == true }
        if (guided.isNotEmpty()) return Options(LiveMatch.dedupe(guided, all), "guide", true)
        // Fixed rule: the feed's (American) broadcaster names never offer a channel that isn't Arabic; and only beIN SPORTS.
        val cast = LiveMatch.byBroadcast(m.broadcasts, all).filter { LiveMatch.bein(it.name) && LiveMatch.arabic(it.name) }
        if (cast.isNotEmpty()) return Options(LiveMatch.dedupe(cast, all), "feed", true)
        LiveChannel.from(prefs(c).getString("l:" + m.competition, null))?.let { p -> all.firstOrNull { it.id == p.id }?.let { return Options(listOf(it), "league", true) } }
        // Fixed rule: the carrying channel unknown, the beIN SPORTS channels to choose from.
        return Options(LiveMatch.beinChoice(all), "bein", false)
    }
}
