package dev.koolest

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The match list itself from Yallakora: the Arabic names, the channel, the time and the score come from the same
 * card, so nothing has to be linked between two sources. ESPN stays only for when the site can't be read.
 */
internal object SiteMatches {
    /** Yallakora writes its times in Cairo time. */
    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    /** The competitions shown (as before: the Saudi ones, Asia's, the world's, Europe's and its big five, with their cups); never youth or women's. */
    private val SHOWN = Regex("الدوري السعودي|دوري روشن|كأس الملك|كأس خادم الحرمين|السوبر السعودي|أبطال آسيا|كأس آسيا|كأس العالم|تصفيات كأس العالم|" +
        "كأس العرب|أبطال أوروبا|الدوري الأوروبي|دوري المؤتمر|الأمم الأوروبية|الدوري الإنجليزي|كأس الاتحاد الإنجليزي|كأس الرابطة الإنجليزية|" +
        "الدوري الإسباني|كأس ملك إسبانيا|الدوري الإيطالي|كأس إيطاليا|الدوري الألماني|كأس ألمانيا|الدوري الفرنسي|كأس فرنسا|ودي")
    private val NOT_SHOWN = Regex("تحت \\d+|سيدات|للسيدات|الشباب تحت|الدرجة|القسم الثاني|الأولى")

    fun shown(competition: String) = SHOWN.containsMatchIn(competition) && !NOT_SHOWN.containsMatchIn(competition)

    /**
     * On now, for the «مباشر» badge and the score: the site says it's on, and its kickoff has come (5 minutes'
     * leeway for clocks) and was less than 3½ hours ago. A match the site still marks as on long after, or before its
     * time, is not shown as live.
     */
    fun liveNow(m: Match, now: Long = System.currentTimeMillis()) =
        m.state == "in" && m.kickoff <= now + 5 * 60_000L && m.kickoff > now - 210 * 60_000L

    /**
     * After midnight the site's page is the new day's: a match of the old list that began and hasn't had the time to
     * end (2½ hours from its kickoff, extra time included) and isn't over stays, before the new day's matches.
     */
    fun keepRunning(old: List<Match>, fresh: List<Match>, now: Long = System.currentTimeMillis()): List<Match> {
        // (only from the same source as the new list: ESPN's English matches never ride along with the site's Arabic ones)
        val sources = fresh.map { it.key.substringBefore(':') }.toSet()
        val carried = old.filter { o ->
            o.state != "post" && o.kickoff <= now && o.kickoff > now - 150 * 60_000L && o.key.substringBefore(':') in sources &&
                fresh.none { it.key == o.key || (it.home == o.home && it.away == o.away) ||
                    (it.homeEn.isNotEmpty() && it.homeEn == o.homeEn && it.awayEn == o.awayEn) }
        }
        return if (carried.isEmpty()) fresh else carried + fresh
    }

    /** The site's matches as the app's matches: live, or starting from 15 minutes ago to a week ahead, by kickoff. */
    fun matches(rows: List<ChannelHints.Row>, now: Long = System.currentTimeMillis()): List<Match> {
        val out = ArrayList<Match>()
        for (r in rows) {
            if (!shown(r.competition)) continue
            val kickoff = try {
                LocalDate.parse(r.day).atTime(LocalTime.parse(r.time.padStart(5, '0'))).atZone(CAIRO).toInstant().toEpochMilli()
            } catch (e: Exception) { continue }
            val state = when (r.state) { "now" -> "in"; "finish" -> "post"; else -> "pre" }
            val wanted = state == "in" || state == "pre" && kickoff >= now - 15 * 60_000L && kickoff < now + 7 * 24 * 3600_000L
            if (!wanted) continue
            fun score(s: String) = if (state == "pre" || s == "-") "" else s
            out += Match("yk:" + r.id, r.competition, r.home, r.away, r.homeLogo, r.awayLogo, kickoff, state,
                score(r.homeScore), score(r.awayScore), "", "", listOf(r.channel).filter { it.isNotBlank() })
        }
        return out.distinctBy { it.key }.sortedBy { it.kickoff }
    }

    /**
     * The competition's rights holder in our region, for a match whose channel isn't announced yet: the Saudi
     * competitions on Thmanyah, Italy's on STC TV SPORTS (STARZPLAY SPORTS), the rest of Europe's leagues and cups and the Champions League on beIN SPORTS. Null
     * otherwise.
     */
    fun rightsChannel(competition: String): String? = rightsChannels(competition).firstOrNull()

    /** The rights holder's channels in the order to try: Italy's on STC TV SPORTS 1, else STARZPLAY SPORTS 1. */
    fun rightsChannels(competition: String): List<String> = when {
        ITALY.containsMatchIn(competition) -> listOf("STC TV SPORTS 1", "STARZPLAY SPORTS 1")
        else -> listOfNotNull(rightsHolder(competition))
    }

    private val ITALY = Regex("الإيطالي|الايطالي|إيطاليا|ايطاليا|(?i)serie a|coppa italia|supercoppa|italian")

    private fun rightsHolder(competition: String): String? = when {
        Regex("السعودي|روشن|كأس الملك|خادم الحرمين").containsMatchIn(competition) -> "ثمانية 1"
        Regex("أوروبا|الأوروبي|المؤتمر|الإنجليزي|الإنجليزية|الإسباني|إسبانيا|الإيطالي|إيطاليا|الألماني|ألمانيا|الفرنسي|فرنسا").containsMatchIn(competition) -> "beIN SPORTS 1"
        else -> null
    }
}
