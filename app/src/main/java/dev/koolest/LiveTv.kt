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
        val n = plain(name).lowercase(Locale.ROOT)
        if ("bein" in n || "be in" in n || "ssc" in n || "بي ان" in n || "بين" in n || "الكاس" in n || "thmanyah" in n || "ثمانية" in n) return 0
        if ("sport" in n || "سبورت" in n || "رياض" in n || "match" in n || "dazn" in n || "arena" in n || "ad sports" in n || "abu dhabi" in n) return 1
        return 2
    }

    fun sportCategory(name: String): Boolean {
        val n = plain(name).lowercase(Locale.ROOT)
        // ("STC EXCLUSIVE ᴴᴰ": STC's sections hold its sports channels and Thmanyah's, with no "sport" in their name)
        return "stc" in n || "starz" in n || "sport" in n || "ssc" in n || "bein" in n || "رياض" in n || "بي ان" in n || "مباريات" in n || "dazn" in n || "thmanyah" in n || "ثمانية" in n
    }

    /** Lower is better: HD or FHD, then unmarked, then SD; 4K and H.265 last. */
    /** Superscript and small-capital letters as plain ones ("ᴴᴰ" is HD, "ʰᵉᵛᶜ" is HEVC): panels decorate names so. */
    fun plain(name: String): String = MatchTitles.plainLetters(java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC))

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
    fun shown(raw: String) = plain(raw).let { name -> QUALITY_TAGS.replace(PREFIX.replace(name, ""), "").replace(Regex("[()\\[\\]]"), "").replace(Regex("\\s+"), " ").trim().ifEmpty { name } }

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

    private fun norm(s: String) = " " + s.lowercase(Locale.ROOT).replace("\u0640", "").replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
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

    private val BROADCASTERS = Regex("(?i)shahid|شاهد|mbc ?action|on ?sport|on ?time|ontime|al ?kass|الكاس|الكأس|abu ?dhabi|ad ?sport|أبوظبي|dubai ?sport|ksa ?sport|sharjah|oman ?sport|thmanyah|thamanyah|thmanya|ثمانية|ثمانيه|ssc|إس إس سي|اس اس سي|alkass|kuwait ?sport|bahrain ?sport|jordan ?sport")

    /** Arab channels that carry matches outside the sports sections too (Shahid, MBC Action, ON Sport...). */
    fun broadcaster(name: String) = BROADCASTERS.containsMatchIn(name)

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
            val names = HashMap<String, String>() // section id → its name (a copy's section decides its order)
            JsonReader(InputStreamReader(open(a.api("get_live_categories")), Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""; var name = ""
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) { "category_id" -> id = r.text(); "category_name" -> name = r.text(); else -> r.skipValue() }
                    r.endObject()
                    names[id] = name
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
                    if (cat in sports || LiveMatch.sportRank(name) < 2 || LiveMatch.broadcaster(name)) out += LiveChannel(id, name.trim(), names[cat].orEmpty())
                }
                r.endArray()
            }
            channels = out.sortedWith(compareBy({ LiveMatch.sportRank(it.name) }, { LiveMatch.rank(it.name) }))
            channelsFor = who
            channelsAt = System.currentTimeMillis()
            android.util.Log.i("OUSWIS", "live: ${channels.size} sports channels")
        }
    }

    /** The sports channels as last read (id, name, section), so the next start has them at once; read again after 6 hours. */
    fun save(f: java.io.File, a: XtreamAccount) = try {
        val list = channels
        if (list.isNotEmpty() && channelsFor == a.server + "|" + a.user)
            f.writeText(channelsFor + "\n" + list.joinToString("\n") { listOf(it.id, it.name, it.category).joinToString("\t") { s -> s.replace('\t', ' ').replace('\n', ' ') } })
        else Unit
    } catch (e: Exception) { }

    fun restore(f: java.io.File, a: XtreamAccount) {
        try {
            if (channels.isNotEmpty() || !f.exists()) return
            val lines = f.readLines()
            if (lines.firstOrNull() != a.server + "|" + a.user) return
            val list = lines.drop(1).mapNotNull { l -> l.split('\t').takeIf { it.size >= 3 }?.let { LiveChannel(it[0], it[1], it[2]) } }
            if (list.isEmpty()) return
            synchronized(lock) {
                if (channels.isNotEmpty()) return
                channels = list; channelsFor = lines[0]; channelsAt = f.lastModified()
            }
            android.util.Log.i("OUSWIS", "live: ${list.size} sports channels from the last time")
        } catch (e: Exception) { }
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

    /** [channels]: the carrying channel's copies in the subscription, best first (the first one plays); [names]: what the sites call it. */
    /**
     * [origin]: which site named the channel («yallakora», «filgoal»), for the log; [guessed]: two matches at the same
     * time were given the same channel and no guide settled it: the card writes the network alone («بي إن سبورت»).
     */
    class Options(val channels: List<LiveChannel>, val source: String, val sure: Boolean, val names: List<String> = emptyList(),
                  val origin: String = "", val guessed: Boolean = false) {
        /** Not announced: the competition's rights holder in our region. */
        val rights get() = source == "rights"
    }

    /**
     * The channel for [m]: the one the Arabic sites (Yallakora, then Filgoal) say carries it, found in the
     * subscription under any prefix and quality ("beIN SPORTS 1" is "AR| beIN SPORTS 1 HD"). Its copies come best
     * first. Nothing else is ever offered: unknown, or not in the subscription, gives no channel.
     */
    fun options(c: Context, m: Match): Options = options(m, channels)

    /** [options] on a given channel list (the rules alone, for the tests too). */
    fun options(m: Match, allIn: List<LiveChannel>, g: Map<String, List<Programme>> = guides, now: Long = System.currentTimeMillis()): Options {
        val all = allIn.filterNot { separator(it.name) } // a section's heading («##### STARZPLAY SPORT F #####») is no channel
        return checked(m, picked(m, all, g, now), all, g, now)
    }

    /**
     * The guides have the last word: when the picked channel's own guide doesn't name the match and another channel of
     * the same network's does, that one (the number a site gave can be wrong: «beIN 1» for a match on beIN 5).
     */
    private fun checked(m: Match, o: Options, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): Options {
        val ch = o.channels.firstOrNull() ?: return o
        if (eventChannel(ch.name) || g.isEmpty()) return o
        fun carries(c: LiveChannel) = g[c.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }
        if (o.channels.any { carries(it) }) return o
        val k = aliasKey(ch.name)
        val hit = familyChannels(family(ch.name), all).firstOrNull { aliasKey(it.name) != k && familyCopies(aliasKey(it.name), all).any { c -> carries(c) } } ?: return o
        return Options(familyCopies(aliasKey(hit.name), all), "guide", true, o.names, o.origin)
    }

    private fun picked(m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): Options {
        // Yallakora's channel first (its own card, else its row by the teams' names); not announced there, Kooora's
        // «where to watch»; then Filgoal's; then the competition's rights holder.
        val yalla = m.broadcasts.filter { m.key.startsWith("yk:") && it.isNotBlank() }.ifEmpty { ChannelHints.channelsFor(m, ChannelHints.YALLA) }
        if (yalla.isEmpty()) kooora(m, all, g, now)?.let { return it }
        val named = yalla.ifEmpty { ChannelHints.channelsFor(m, ChannelHints.FILGOAL) }
        val origin = if (yalla.isNotEmpty()) "yallakora" else if (named.isNotEmpty()) "filgoal" else ""
        // The subscription's own guide outranks the site's number within the same network: a site once named ثمانية 3
        // for a match the panel's ثمانية 2 was showing (its guide says which match each channel plays now).
        byGuide(m, all, named, g, now)?.let { return it }
        if (named.isNotEmpty()) {
            // a network named without its number («ثمانية»): its channel whose guide names the match, else its number 1
            val copies = carrier(named, all).ifEmpty { named.firstNotNullOfOrNull { platform(it, m, all, g, now) }.orEmpty() }
            return Options(copies, if (copies.isEmpty()) "none" else "site", copies.isNotEmpty(), named, origin)
        }
        // not announced yet: the competition's rights holder
        val rights = SiteMatches.rightsChannels(m.competition).ifEmpty { return Options(emptyList(), "none", false, emptyList()) }
        for (r in rights) { // the first of them the subscription has
            val copies = carrier(listOf(r), all)
            if (copies.isNotEmpty()) return Options(copies, "rights", true, listOf(r))
        }
        return Options(emptyList(), "none-rights", false, rights)
    }

    /** One channel's copies (its key, "bein5"), regular ones only, in the order to try. */
    fun familyCopies(key: String, all: List<LiveChannel> = channels) =
        all.filter { !separator(it.name) && aliasKey(it.name) == key && !eventChannel(it.name) }.distinctBy { it.id }.sortedBy { copyOrder(it) }

    /** A network's numbered channels (bein1, bein2…), each its best copy, by number: for the player's Up and Down. */
    fun familyChannels(fam: String, all: List<LiveChannel> = channels): List<LiveChannel> =
        if (fam.isEmpty()) emptyList() else all.filter { !separator(it.name) && !eventChannel(it.name) }.groupBy { aliasKey(it.name) }
            .filterKeys { k -> k.length > fam.length && k.startsWith(fam) && k.substring(fam.length).all { c -> c.isDigit() } }
            .toSortedMap(compareBy { it.substring(fam.length).toInt() }).values.map { v -> v.minByOrNull { copyOrder(it) }!! }

    /** The network of a channel: "bein" for «beIN SPORTS 5 HD» ("" for none known). */
    fun family(name: String) = aliasKey(name).trimEnd { it.isDigit() }

    /**
     * Two matches at the same time (kickoffs within 100 minutes, neither over) never on one channel. Where they meet,
     * the channel's own guide says which of them it shows; each other one goes to the network's channel whose guide
     * names it. Left unsettled, a match keeps a free number of its network (Up and Down in the player correct it) and
     * is marked guessed: the card then writes the network alone. Only reads the guides already fetched.
     */
    fun spread(list: List<Match>, out: MutableMap<String, Options>, all: List<LiveChannel> = channels,
               g: Map<String, List<Programme>> = guides, now: Long = System.currentTimeMillis()) {
        fun first(m: Match) = out[m.key]?.channels?.firstOrNull()?.let { aliasKey(it.name) }.orEmpty()
        fun carries(chKey: String, m: Match) = familyCopies(chKey, all).any { c ->
            g[c.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) } }
        val live = list.filter { it.state != "post" }
        for (m in live) {
            val k = first(m)
            if (k.isEmpty() || k.trimEnd { it.isDigit() } == k) continue // a numbered channel of a known network only
            val rivals = live.filter { it.key != m.key && Math.abs(it.kickoff - m.kickoff) < 100 * 60_000L && first(it) == k }
            if (rivals.isEmpty()) continue
            val group = listOf(m) + rivals
            // the one the channel's guide names keeps it (a guide naming them all at once settles nothing: the sites stand)
            val named = group.filter { carries(k, it) }
            if (named.size > 1) continue
            val keeper = named.firstOrNull()
            for (x in group) {
                if (x === keeper) continue
                val o = out[x.key] ?: continue
                val fam = family(o.channels[0].name)
                val taken = live.filter { it.key != x.key && Math.abs(it.kickoff - x.kickoff) < 100 * 60_000L }.map { first(it) }.toSet()
                val byGuide = familyChannels(fam, all).map { aliasKey(it.name) }.firstOrNull { it != k && it !in taken && carries(it, x) }
                if (byGuide != null) { out[x.key] = Options(familyCopies(byGuide, all), "guide", true, o.names, o.origin); moved(x, k, byGuide, "guide"); continue }
                if (keeper == null && x === group.first()) { out[x.key] = Options(o.channels, o.source, o.sure, o.names, o.origin, guessed = true); moved(x, k, k, "unsure"); continue }
                val free = familyChannels(fam, all).map { aliasKey(it.name) }.firstOrNull { it !in taken && it != k } ?: k
                out[x.key] = Options(familyCopies(free, all).ifEmpty { o.channels }, o.source, o.sure, o.names, o.origin, guessed = true)
                moved(x, k, free, "unsure")
            }
        }
    }

    private fun moved(m: Match, from: String, to: String, why: String) =
        try { android.util.Log.i("OUSWIS", "match spread: ${m.key.substringAfter(':')} $from -> $to ($why)") } catch (e: Throwable) { } // (no Log in unit tests)

    /** Kooora's platforms for the match, in its order: the first the subscription carries, as [platform] picks it. */
    fun kooora(m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): Options? {
        for (p in ChannelHints.koooraFor(m)) platform(p, m, all, g, now)?.let { return Options(it, "kooora", true, listOf(p)) }
        return null
    }

    /**
     * A platform's channel in the subscription: a numbered one ("Abu Dhabi Sports 1", "beIN Sports Mena 2") that very
     * channel; a whole network ("stc tv", "Thmanyah") its channel whose guide names the match, else its number 1.
     */
    fun platform(p: String, m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): List<LiveChannel>? {
        val key = aliasKey(p)
        val fam = key.trimEnd { it.isDigit() }
        // a platform, not a channel («Starz Play App», «stc tv»): STC's sports channels and STARZPLAY's, by their guides,
        // else STC TV SPORTS 1, else STARZPLAY SPORTS 1
        if (key == fam && (fam == "stctv" || fam == "starzplay")) {
            fun carries(ch: LiveChannel) = g[ch.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }
            val members = familyChannels("stctv", all) + familyChannels("starzplay", all)
            val hit = members.firstOrNull { familyCopies(aliasKey(it.name), all).any { c -> carries(c) } }
            val k = hit?.let { aliasKey(it.name) } ?: listOf("stctv1", "starzplay1").firstOrNull { one -> members.any { aliasKey(it.name) == one } }
            if (k != null) return familyCopies(k, all)
        }
        if (fam.isNotEmpty() && key == fam) {
            val members = all.filter { aliasKey(it.name).let { k -> k != fam && k.trimEnd { c -> c.isDigit() } == fam } }
            fun carries(ch: LiveChannel) = g[ch.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }
            if (members.isNotEmpty()) {
                val hit = members.sortedBy { if (eventChannel(it.name)) 1 else 0 }.firstOrNull { ch -> carries(ch) }
                // (a PPV or event channel only by its guide)
                if (hit != null && eventChannel(hit.name)) return listOf(hit)
                val k = hit?.let { aliasKey(it.name) } ?: (fam + "1").takeIf { one -> members.any { aliasKey(it.name) == one && !eventChannel(it.name) } }
                if (k != null) return all.filter { aliasKey(it.name) == k && !eventChannel(it.name) }.distinctBy { it.id }.sortedBy { copyOrder(it) }
            }
        }
        return carrier(listOf(p), all).ifEmpty { null }
    }

    /** The channel of the named network whose guide names both teams around the kickoff, when another than the site's. */
    fun byGuide(m: Match, all: List<LiveChannel>, named: List<String>, g: Map<String, List<Programme>>, now: Long): Options? {
        if (g.isEmpty()) return null
        val families = (named.ifEmpty { SiteMatches.rightsChannels(m.competition) }).map { aliasKey(it).trimEnd { c -> c.isDigit() } }.filter { it.isNotEmpty() }.toSet()
        if (families.isEmpty()) return null
        val hit = all.sortedBy { if (eventChannel(it.name)) 1 else 0 }.firstOrNull { ch -> // the regular channels before an event one
            aliasKey(ch.name).trimEnd { c -> c.isDigit() } in families &&
                g[ch.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }
        } ?: return null
        val key = aliasKey(hit.name)
        if (named.any { aliasKey(it) == key } && !eventChannel(hit.name)) return null // the site and the guide agree: the site's way stands
        // (an event channel its guide names: that one alone; the network's regular channels never mix with it)
        val copies = if (eventChannel(hit.name)) listOf(hit) else all.filter { aliasKey(it.name) == key && !eventChannel(it.name) }.distinctBy { it.id }.sortedBy { copyOrder(it) }
        return Options(copies, "guide", true, listOf(LiveMatch.shown(hit.name)))
    }

    private val PROVIDER_PREFIX = Regex("^\\s*(?:[A-Za-z]{2,3}|\\d{1,2}[Kk])\\s*[|:]\\s*")
    private val FOREIGN = Regex("^\\s*(?!AR\\b)[A-Za-z]{2,3}\\s*[|:]")
    private val FHD = Regex("(?i)\\b(fhd|1080p?)\\b")
    private val HD_ONLY = Regex("(?i)\\bhd\\b")

    /** Which copy first (as OUSWIS TV): quality (HD, then FHD, unmarked, SD; RAW, LQ, 4K and H.265 last), then an Arabic or unprefixed name before a foreign one. */
    /** STC's own sections («STC EXCLUSIVE ᴴᴰ», «… ʰᵉᵛᶜ») carry the copies that play: theirs first, then the others. */
    /** Then the SPORT 4K section's short names for STC's channels («SPO: STC 1 ᴿᴬᵂ»), then the rest. */
    private fun sectionRank(c: LiveChannel) = when {
        LiveMatch.plain(c.category).lowercase(Locale.ROOT).contains("stc exclusive") -> 0L
        SPO_STC.containsMatchIn(LiveMatch.plain(c.name)) -> 1_000_000_000L
        else -> 2_000_000_000L
    }
    private val SPO_STC = Regex("(?i)^\\s*spo\\s*[|:]\\s*stc\\b")

    /** Which copy first: STC's own sections, then [copyRank]. */
    fun copyOrder(c: LiveChannel): Long = sectionRank(c) + copyRank(c.name)

    /** A section's heading among the channels: a name with a run of the same mark («#####», «====», «----»). */
    fun separator(name: String) = SEPARATOR.containsMatchIn(name)
    private val SEPARATOR = Regex("([#=\\-_*~+])\\1{2,}")

    /** A pay-per-view or one-event channel («THMANYAH MINASA PPV 38»): only when its own guide names the match. */
    fun eventChannel(name: String) = EVENT.containsMatchIn(LiveMatch.plain(name))
    private val EVENT = Regex("(?i)\\bppv\\b|\\bpay ?per ?view\\b|\\bevents?\\b|\\bminasa\\b|منصة|الحدث")

    fun copyRank(raw: String): Long {
        val name = LiveMatch.plain(raw) // "ᴴᴰ" is HD, "ʰᵉᵛᶜ" is H.265
        val body = PROVIDER_PREFIX.replaceFirst(name, "")
        val foreign = FOREIGN.containsMatchIn(name) && !name.trim().uppercase(Locale.ROOT).startsWith("UHD")
        return LiveMatch.quality(body) * 100_000_000L + (if (foreign) 10_000_000L else 0L) +
            (if (FHD.containsMatchIn(name) && !HD_ONLY.containsMatchIn(name)) 500_000L else 0L) + (name.hashCode() and 511)
    }

    /** The subscription's copies of the first channel the sites name that it has: the exact name first, then the loose one. */
    fun carrier(names: List<String>, allIn: List<LiveChannel>): List<LiveChannel> {
        val all = allIn.filterNot { separator(it.name) }
        for (pass in 0..2) {
            for (raw in names) {
                val key = when (pass) { 0 -> ChannelHints.hintKey(raw); 1 -> ChannelHints.looseKey(raw); else -> aliasKey(raw) }
                if (key.length < 4) continue
                val pool = all.filter { !eventChannel(it.name) && (when (pass) { 0 -> ChannelHints.hintKey(it.name); 1 -> ChannelHints.looseKey(it.name); else -> aliasKey(it.name) }) == key }
                // (STC's short names, «SPO: STC 1 ᴿᴬᵂ», are copies of the same channel: in the list after STC EXCLUSIVE's)
                val spo = aliasKey(raw).takeIf { it.isNotEmpty() }?.let { ak ->
                    all.filter { !eventChannel(it.name) && SPO_STC.containsMatchIn(LiveMatch.plain(it.name)) && aliasKey(it.name) == ak } }.orEmpty()
                if (pool.isNotEmpty()) return (pool + spo).distinctBy { it.id }.sortedBy { copyOrder(it) }
            }
        }
        return emptyList()
    }

    // The Arab sports networks under every spelling a site or a panel uses: Arabic or Latin letters, with or without
    // "Sports", a country prefix, quality tags, Arabic-Indic digits.
    private val FAMILIES = listOf(
        "thmanyah" to Regex("thmanyah|thamanyah|thmanyh|thmanya|thamanya|thamaniya|thmaniya|ثمانيه"),
        "ssc" to Regex("\\bssc\\b|اس اس سي|اس\\.? ?اس\\.? ?سي"),
        "bein" to Regex("be ?in|بي ?ان"),
        "adsports" to Regex("abu ?dhabi ?sports?|\\bad ?sports?|ابوظبي الرياضيه|ابو ظبي الرياضيه"),
        "alkass" to Regex("al ?kass|الكاس"),
        "dubaisports" to Regex("dubai ?sports?|دبي الرياضيه"),
        "shahid" to Regex("shahid|شاهد"),
        // STC's own sports channels and STARZPLAY's (Italy's league in the viewer's region), in Latin or Arabic letters
        "starzplay" to Regex("starz ?play|ستارز ?بلاي|ستارزبلاي"),
        // («STC 1» and «SPO: STC 1 ᴿᴬᵂ» are STC TV SPORTS 1, as «STC SPORT 1 GOBX»)
        "stctv" to Regex("\\bstc ?tv\\b|\\bstc ?sports?\\b|\\bstc ?(?=\\d)|اس ?تي ?سي"),
    )
    private val EXTRAS = listOf("extra" to Regex("\\bx?tra\\b|\\bextra\\b|اكسترا"), "max" to Regex("\\bmax\\b|ماكس"),
        "premium" to Regex("premium|بريميوم"), "news" to Regex("\\bnews\\b|اخباري"), "plus" to Regex("\\bplus\\b|بلس"))

    private val FAMILY_AR = mapOf("thmanyah" to "ثمانية", "ssc" to "إس إس سي", "bein" to "بي إن سبورت", "adsports" to "أبوظبي الرياضية",
        "alkass" to "الكأس", "dubaisports" to "دبي الرياضية", "shahid" to "شاهد سبورت", "starzplay" to "ستارز بلاي", "stctv" to "إس تي سي")
    private val EXTRA_AR = mapOf("extra" to "إكسترا", "max" to "ماكس", "premium" to "بريميوم", "news" to "الإخبارية", "plus" to "بلس")

    /**
     * A channel's short Arabic name for the match cards: "F: SHAHID SPORT 1" is «شاهد سبورت ١», "beIN SPORTS 1"
     * «بي إن سبورت ١», "STC: STC TV SPORTS 1 ᴴᴰ" «إس تي سي ١», "SA| THMANYAH 1 HD" «ثمانية ١»; a channel of no known
     * network keeps its own (clean) name.
     */
    fun shortArabic(name: String): String {
        if (name.isBlank()) return name
        val key = aliasKey(name)
        val fam = FAMILY_AR.keys.firstOrNull { key.startsWith(it) } ?: return LiveMatch.shown(name)
        var rest = key.removePrefix(fam)
        val words = arrayListOf(FAMILY_AR.getValue(fam))
        for ((e, ar) in EXTRA_AR) if (rest.startsWith(e)) { words += ar; rest = rest.removePrefix(e) }
        if (rest.isNotEmpty() && rest.all { it.isDigit() }) words += rest.map { '٠' + (it - '0') }.joinToString("")
        return words.joinToString(" ")
    }

    private val NUMBER_WORD_LIST = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
    private val NUMBER_WORDS = Regex("\\b(" + NUMBER_WORD_LIST.joinToString("|") + ")\\b")

    /** "THMANYAH 1 HD", "SA| Thmanyah Sports 1" and "ثمانية ١" are all "thmanyah1"; "" for a channel of no known network. */
    fun aliasKey(name: String): String {
        var n = MatchTitles.channelName(java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC)).lowercase(Locale.ROOT)
        n = n.replace(Regex("[\\u064b-\\u065f\\u0640]"), "").replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ة', 'ه').replace('ى', 'ي')
        n = buildString { for (ch in n) append(if (ch in '٠'..'٩') ('0' + (ch - '٠')) else if (ch in '۰'..'۹') ('0' + (ch - '۰')) else ch) }
        n = NUMBER_WORDS.replace(n) { w -> (NUMBER_WORD_LIST.indexOf(w.value) + 1).toString() } // "ALKASS Five" is AL KASS 5
        val family = FAMILIES.firstOrNull { it.second.containsMatchIn(n) }?.first ?: return ""
        val extras = EXTRAS.filter { it.second.containsMatchIn(n) }.joinToString("") { it.first }
        // the channel's number: the first short one ("1080p" or a year is no channel number)
        val number = Regex("\\d+").findAll(n).map { it.value }.firstOrNull { it.length <= 2 }?.trimStart('0').orEmpty()
        return family + extras + number
    }

    /** A copy's label in the player's quality list: "HD", "FHD", "4K", "SD" (or "" when unmarked), with its provider prefix when it has one. */
    fun qualityLabel(raw: String): String {
        val name = LiveMatch.plain(raw)
        val n = name.uppercase(Locale.ROOT)
        val q = when {
            Regex("\\b(4K|UHD|2160P?)\\b").containsMatchIn(n) -> "4K"
            Regex("\\b(FHD|1080P?)\\b").containsMatchIn(n) -> "FHD"
            Regex("\\b(HD|720P?)\\b").containsMatchIn(n) -> "HD"
            Regex("\\bSD\\b").containsMatchIn(n) -> "SD"
            else -> ""
        }
        val codec = if (Regex("\\b(H\\.?265|HEVC|X265)\\b").containsMatchIn(n)) " H.265" else if (Regex("\\b(RAW|LQ)\\b").containsMatchIn(n)) " " + Regex("\\b(RAW|LQ)\\b").find(n)!!.value else ""
        val prefix = Regex("^\\s*([A-Za-z]{2,3})\\s*[|:]").find(name)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        return (q + codec).trim() + if (prefix != null) " ($prefix)" else ""
    }
}
