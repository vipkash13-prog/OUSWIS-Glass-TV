package dev.koolest

import java.util.Locale

/**
 * Who carries each competition in the viewer's region (Saudi Arabia), as a table the viewer can change in Settings
 * (the rights change every season). The table names the broadcaster only; each match's channel number comes from the
 * sites and the subscription's own guides (LiveTv).
 */
internal object Carriers {
    /** The six broadcasters, by the network key LiveTv.aliasKey gives their channels, and their name as shown. */
    val ALL = linkedMapOf(
        "thmanyah" to "Thmanyah", "bein" to "beIN SPORTS", "starzplay" to "STARZPLAY",
        "stctv" to "STC TV", "mbcaction" to "MBC ACTION", "shahid" to "Shahid")

    /** A broadcaster's channel to try when nothing else is known: its number 1, or its one channel. */
    val FIRST = mapOf("thmanyah" to "ثمانية 1", "bein" to "beIN SPORTS 1", "starzplay" to "STARZPLAY SPORTS 1",
        "stctv" to "STC TV SPORTS 1", "mbcaction" to "MBC ACTION", "shahid" to "SHAHID SPORT 1")

    class Row(val id: String, val pattern: Regex, val defaults: List<String>)

    /** The table's rows, the first that matches a competition decides (the cups first: «كأس العالم» is no league). */
    val ROWS = listOf(
        Row("cups", Regex("أبطال أوروبا|أبطال آسيا|(?<!تصفيات )كأس العالم(?! للأندية)|(?i)champions league|afc champions|(?<!club )world cup(?! qual)"), listOf("bein")),
        Row("saudi", Regex("السعودي|روشن|كأس الملك|خادم الحرمين|(?i)saudi|roshn|king'?s cup"), listOf("thmanyah")),
        Row("eng_esp_fra", Regex("الإنجليزي|الإنجليزية|الإسباني|إسبانيا|الفرنسي|فرنسا|(?i)premier league|english|fa cup|la ?liga|spanish|copa del rey|ligue 1|french|coupe de france"), listOf("bein")),
        Row("italy", Regex("الإيطالي|الايطالي|إيطاليا|ايطاليا|(?i)serie a|coppa italia|supercoppa|italian"), listOf("stctv", "starzplay")),
        Row("germany", Regex("الألماني|ألمانيا|(?i)bundesliga|german|dfb"), listOf("mbcaction", "shahid")),
        // (not in the viewer's table: kept as before, Europe's other club cups on beIN SPORTS)
        Row("europe", Regex("الدوري الأوروبي|المؤتمر|(?i)europa|conference league"), listOf("bein")),
    )

    /** The viewer's changes (row id → broadcasters; an empty list is «no broadcaster»), set from Settings. */
    @Volatile var overrides: Map<String, List<String>> = emptyMap()

    fun broadcasters(row: Row): List<String> = overrides[row.id] ?: row.defaults

    fun row(competition: String): Row? = ROWS.firstOrNull { it.pattern.containsMatchIn(competition) }

    /** The broadcasters of [competition] in the table (none for one it doesn't list). */
    fun forCompetition(competition: String): List<String> = row(competition)?.let { broadcasters(it) }.orEmpty()

    fun name(id: String) = ALL[id] ?: id

    /** «STC TV / STARZPLAY» for a row's value in Settings. */
    fun names(ids: List<String>) = ids.joinToString(" / ") { name(it) }

    /** Saved as «stctv,starzplay» (empty: no broadcaster); unknown ids are dropped. */
    fun parse(s: String): List<String> = s.split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { it in ALL }

    // ---- a guide's programme at the match's time ----

    /** What a channel's guide says at the match's time. */
    const val CARRIES = 0
    const val UNKNOWN = 1
    const val OTHER_MATCH = 2
    const val OTHER_SPORT = 3
    const val DEAD = 4
    const val TAKEN = 5

    private val VERSUS = Regex("(?i)\\S\\s+(?:v|vs\\.?|x|×|ضد)\\s+\\S")
    private val SPORTS = Regex("(?i)rugby|رجبي|ركبي|الرغبي|tennis|تنس|basket|السلة|\\bnba\\b|\\bnfl\\b|formula|\\bf1\\b|فورمولا|golf|جولف|غولف|" +
        "cricket|كريكيت|\\bufc\\b|\\bmma\\b|boxing|ملاكمة|\\bwwe\\b|wrestling|مصارعة|volley|الطائرة|handball|كرة اليد|hockey|هوكي|cycling|" +
        "دراجات|motogp|moto ?gp|snooker|سنوكر|darts|baseball|padel|بادل|nascar|indycar|athletics|ألعاب القوى|swimming|سباحة|horse|فروسية|" +
        "sailing|surf|ski\\b|esports|رياضات إلكترونية")

    /** Another sport's programme («Rugby: Italy vs France»): never this football match. */
    fun otherSport(title: String) = SPORTS.containsMatchIn(title)

    /** Another match: two sides named («A vs B», «A × B»; a dash is no sign: «beIN SPORTS - Live»). */
    fun otherMatch(title: String) = VERSUS.containsMatchIn(title)

    /**
     * What [programmes] (one channel's guide, all its copies) show at the match: [CARRIES] when one names both teams
     * around the kickoff; [OTHER_SPORT] or [OTHER_MATCH] when the programme on at the match's time is something else;
     * [UNKNOWN] when the guide says nothing either way (no guide, or a plain title such as «beIN SPORTS»). The second
     * value is the programme's title.
     */
    fun status(programmes: List<Programme>, m: Match, now: Long): Pair<Int, String> {
        if (programmes.any { LiveMatch.carries(it, m.kickoff, now, m.homeEn, m.home, m.awayEn, m.away) }) return CARRIES to ""
        // the programme on a quarter of an hour into the match (or now, for one already on)
        val at = maxOf(if (m.kickoff > 0) m.kickoff else now, now) + 15 * 60_000L
        val on = programmes.firstOrNull { it.start <= at && it.end > at } ?: return UNKNOWN to ""
        val t = on.title.trim()
        return when {
            otherSport(t) -> OTHER_SPORT to t
            LiveMatch.isRerun(t) -> OTHER_MATCH to t
            otherMatch(t) -> OTHER_MATCH to t
            else -> UNKNOWN to t
        }
    }
}
