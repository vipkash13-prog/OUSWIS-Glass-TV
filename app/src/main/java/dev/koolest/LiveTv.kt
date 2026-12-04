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
        val t = bare(norm(title))
        return names.any { n -> forms(n).any { f -> f.trim().length >= 3 && t.contains(f) } }
    }

    // «الأهلي» / "Al Ahli" / "Al-Ahli Jeddah" / «أهلي جدة»: the Arabic article off every word, and the team's name with
    // and without its city
    private val CITY = setOf("jeddah", "jedda", "riyadh", "dammam", "makkah", "mecca", "medina", "madinah", "saudi", "ksa", "dubai",
        "abu", "dhabi", "doha", "cairo", "جده", "رياض", "دمام", "مكه", "مدينه", "سعودي", "قاهره", "دبي")
    private fun bare(s: String) = " " + s.trim().split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
        if (w.length > 4 && w.startsWith("ال")) w.substring(2) else w } + " "
    private fun forms(name: String): List<String> {
        val b = bare(norm(name))
        val words = b.trim().split(' ').filter { it.isNotEmpty() }
        val noCity = words.filter { it !in CITY }
        return listOf(b, " " + noCity.joinToString(" ") + " ").distinct().filter { it.trim().isNotEmpty() }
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
    fun scan(a: XtreamAccount, maxAge: Long = 3 * 3600_000L) {
        val who = a.server + "|" + a.user
        if (who == guidesFor && System.currentTimeMillis() - guidesAt < maxAge) return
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
    /** [guessed]: a network named without its number, and no guide named the match: its number 1, not confirmed. */
    class Options(val channels: List<LiveChannel>, val source: String, val sure: Boolean, val names: List<String> = emptyList(), val guessed: Boolean = false) {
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
    fun options(m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>> = guides, now: Long = System.currentTimeMillis()): Options {
        // Yallakora's channel first (its own card, else its row by the teams' names); not announced there, Kooora's
        // «where to watch»; then Filgoal's; then the competition's rights holder.
        val yalla = m.broadcasts.filter { m.key.startsWith("yk:") && it.isNotBlank() }.ifEmpty { ChannelHints.channelsFor(m, ChannelHints.YALLA) }
        if (yalla.isEmpty()) kooora(m, all, g, now)?.let { return it }
        val named = yalla.ifEmpty { ChannelHints.channelsFor(m, ChannelHints.FILGOAL) }
        // The subscription's own guide outranks the site's number within the same network: a site once named ثمانية 3
        // for a match the panel's ثمانية 2 was showing (its guide says which match each channel plays now).
        byGuide(m, all, named, g, now)?.let { return it }
        if (named.isNotEmpty()) {
            // a network named without its number («ثمانية»): its channel whose guide names the match, else its number 1
            carrier(named, all).takeIf { it.isNotEmpty() }?.let { return Options(it, "site", true, named) }
            val pick = named.firstNotNullOfOrNull { platformPick(it, m, all, g, now) }
            return Options(pick?.first.orEmpty(), if (pick == null) "none" else "site", pick != null, named, pick?.second ?: false)
        }
        // not announced yet: the competition's rights holder
        val rights = SiteMatches.rightsChannels(m.competition).ifEmpty { return Options(emptyList(), "none", false, emptyList()) }
        for (r in rights) { // the first of them the subscription has
            val copies = carrier(listOf(r), all)
            if (copies.isNotEmpty()) return Options(copies, "rights", true, listOf(r))
        }
        return Options(emptyList(), "none-rights", false, rights)
    }

    /** Kooora's platforms for the match, in its order: the first the subscription carries, as [platform] picks it. */
    fun kooora(m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): Options? {
        for (p in ChannelHints.koooraFor(m)) platformPick(p, m, all, g, now)?.let { return Options(it.first, "kooora", true, listOf(p), it.second) }
        return null
    }

    fun platform(p: String, m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): List<LiveChannel>? = platformPick(p, m, all, g, now)?.first

    /**
     * A platform's channel in the subscription: a numbered one ("Abu Dhabi Sports 1", "beIN Sports Mena 2") that very
     * channel; a whole network ("stc tv", "Thmanyah") its channel whose guide names the match, else its number 1.
     */
    fun platformPick(p: String, m: Match, all: List<LiveChannel>, g: Map<String, List<Programme>>, now: Long): Pair<List<LiveChannel>, Boolean>? {
        val key = aliasKey(p)
        val fam = key.trimEnd { it.isDigit() }
        if (fam.isNotEmpty() && key == fam) {
            val members = all.filter { aliasKey(it.name).let { k -> k != fam && k.trimEnd { c -> c.isDigit() } == fam } }
            fun carries(ch: LiveChannel) = g[ch.id].orEmpty().any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }
            if (members.isNotEmpty()) {
                val hit = members.sortedBy { if (eventChannel(it.name)) 1 else 0 }.firstOrNull { ch -> carries(ch) }
                // (a PPV or event channel only by its guide)
                if (hit != null && eventChannel(hit.name)) return listOf(hit) to false
                val k = hit?.let { aliasKey(it.name) } ?: (fam + "1").takeIf { one -> members.any { aliasKey(it.name) == one && !eventChannel(it.name) } }
                if (k != null) return familyCopies(k, all) to (hit == null) // number 1 for want of a guide: not confirmed
            }
        }
        return carrier(listOf(p), all).ifEmpty { null }?.let { it to false }
    }

    /** One channel's copies (its key, "thmanyah2"), regular ones only, in the order to try. */
    fun familyCopies(key: String, all: List<LiveChannel> = channels) =
        all.filter { aliasKey(it.name) == key && !eventChannel(it.name) }.distinctBy { it.id }.sortedBy { copyOrder(it) }

    /** A network's numbered channels (thmanyah1, thmanyah2…), each its best copy, by number: for the player's Up and Down. */
    fun familyChannels(fam: String, all: List<LiveChannel> = channels): List<LiveChannel> =
        all.filter { !eventChannel(it.name) }.groupBy { aliasKey(it.name) }
            .filterKeys { k -> k.length > fam.length && k.startsWith(fam) && k.substring(fam.length).all { c -> c.isDigit() } }
            .toSortedMap(compareBy { it.substring(fam.length).toInt() }).values.map { v -> v.minByOrNull { copyOrder(it) }!! }

    fun family(name: String) = aliasKey(name).trimEnd { it.isDigit() }

    /**
     * Two matches at the same time (within 100 minutes) never on one number: a guessed one ([Options.guessed]) moves
     * to its network's next number no match at that time has, still marked guessed (the card writes the network alone).
     */
    fun spread(list: List<Match>, out: MutableMap<String, Options>, all: List<LiveChannel> = channels) {
        for (m in list.sortedBy { if (out[it.key]?.guessed == true) 1 else 0 }) {
            val o = out[m.key] ?: continue
            if (!o.guessed || o.channels.isEmpty()) continue
            val taken = list.filter { it.key != m.key && Math.abs(it.kickoff - m.kickoff) < 100 * 60_000L }
                .mapNotNull { out[it.key]?.channels?.firstOrNull()?.let { c -> aliasKey(c.name) } }.toSet()
            if (aliasKey(o.channels[0].name) !in taken) continue
            val free = familyChannels(family(o.channels[0].name), all).map { aliasKey(it.name) }.firstOrNull { it !in taken } ?: continue
            out[m.key] = Options(familyCopies(free, all), o.source, o.sure, o.names, true)
        }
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
    private fun sectionRank(c: LiveChannel) = if (LiveMatch.plain(c.category).lowercase(Locale.ROOT).contains("stc exclusive")) 0L else 1_000_000_000L

    /** Which copy first: STC's own sections, then [copyRank]. */
    fun copyOrder(c: LiveChannel): Long = sectionRank(c) + copyRank(c.name)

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
    fun carrier(names: List<String>, all: List<LiveChannel>): List<LiveChannel> {
        for (pass in 0..2) {
            for (raw in names) {
                val key = when (pass) { 0 -> ChannelHints.hintKey(raw); 1 -> ChannelHints.looseKey(raw); else -> aliasKey(raw) }
                if (key.length < 4) continue
                val pool = all.filter { !eventChannel(it.name) && (when (pass) { 0 -> ChannelHints.hintKey(it.name); 1 -> ChannelHints.looseKey(it.name); else -> aliasKey(it.name) }) == key }
                if (pool.isNotEmpty()) return pool.distinctBy { it.id }.sortedBy { copyOrder(it) }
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
        "stctv" to Regex("\\bstc ?tv\\b|\\bstc ?sports?\\b|اس ?تي ?سي"),
    )
    private val EXTRAS = listOf("extra" to Regex("\\bx?tra\\b|\\bextra\\b|اكسترا"), "max" to Regex("\\bmax\\b|ماكس"),
        "premium" to Regex("premium|بريميوم"), "news" to Regex("\\bnews\\b|اخباري"), "plus" to Regex("\\bplus\\b|بلس"))

    private val FAMILY_AR = mapOf("thmanyah" to "ثمانية", "ssc" to "إس إس سي", "bein" to "بي إن سبورت", "adsports" to "أبوظبي الرياضية",
        "alkass" to "الكأس", "dubaisports" to "دبي الرياضية", "shahid" to "شاهد", "starzplay" to "ستارز بلاي", "stctv" to "إس تي سي")
    private val EXTRA_AR = mapOf("extra" to "إكسترا", "max" to "ماكس", "premium" to "بريميوم", "news" to "الإخبارية", "plus" to "بلس")

    /**
     * A channel's short Arabic name for the match card: "STC: STC TV SPORTS 1 ᴴᴰ" is «إس تي سي ١», "beIN SPORTS 1"
     * «بي إن سبورت ١», "SA| THMANYAH 1 HD" «ثمانية ١»; a channel of no known network keeps its own (clean) name.
     */
    fun shortArabic(name: String): String {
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
