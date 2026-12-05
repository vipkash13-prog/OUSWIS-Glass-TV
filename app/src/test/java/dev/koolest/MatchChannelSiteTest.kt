package dev.koolest

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A match's channel comes only from what the Arabic site writes for it; found in the subscription; nothing else offered. */
class MatchChannelSiteTest {
    private val all = listOf(
        LiveChannel("106", "US (Peacock 002) | Goal Rush: Matchweek 13 (2026)", "10"),
        LiveChannel("108", "US| ESPN 2 HD", "10"),
        LiveChannel("104", "FR| beIN SPORTS 1 4K", "10"),
        LiveChannel("110", "AR| beIN SPORTS 1 SD", "10"),
        LiveChannel("109", "beIN SPORTS 1 FHD", "10"),
        LiveChannel("101", "AR| beIN SPORTS 1 HD", "10"),
        LiveChannel("102", "beIN SPORTS 2", "10"),
        LiveChannel("111", "AR| SSC 1 HD", "10"),
        LiveChannel("112", "Thmanyah 1", "10"),
    )
    private fun match(home: String, away: String, homeEn: String, awayEn: String) =
        Match("esp.1:1", "الدوري الإسباني", home, away, "", "", 0L, "pre", "", "", homeEn, awayEn, listOf("ESPN+", "Peacock"))

    private val page = """<div><a href="/x?liveScoreMatchId=1"><div class="teamA"><p>برشلونة</p></div><div class="teamB"><p>أتلتيكو مدريد</p></div>
        <div class="channel icon-channel">beIN SPORTS 1</div></a><a href="/x?liveScoreMatchId=2"><div class="teamA"><p>الهلال</p></div>
        <div class="teamB"><p>النصر</p></div><div class="channel icon-channel">ثمانية 1 / SSC 1</div></a>
        <a href="/x?liveScoreMatchId=3"><div class="teamA"><p>ليفربول</p></div><div class="teamB"><p>سندرلاند</p></div><div class="channel icon-channel"></div></a></div>"""

    private fun load() = ChannelHints.setRowsForTest(ChannelHints.parseYalla(page, "2026-12-03").map { arrayOf(it.site, it.day, it.home, it.away, it.channel) }.toTypedArray())

    @Test fun theSiteNamesTheChannelItsCopiesHdFirst() {
        load()
        val m = match("Barcelona", "Atletico Madrid", "Barcelona", "Atletico Madrid")
        assertEquals(listOf("beIN SPORTS 1"), ChannelHints.channelsFor(m))
        assertEquals(listOf("101", "109", "110", "104"), LiveTv.carrier(ChannelHints.channelsFor(m), all).map { it.id })
        assertEquals(listOf("HD (AR)", "FHD", "SD (AR)", "4K (FR)"), LiveTv.carrier(ChannelHints.channelsFor(m), all).map { LiveTv.qualityLabel(it.name) })
    }

    @Test fun theGuideOutranksTheSitesNumberInTheSameNetwork() {
        val kickoff = 1_764_772_800_000L
        val ch = listOf(LiveChannel("201", "AR| THMANYAH 2 HD", "10"), LiveChannel("202", "AR| THMANYAH 3 HD", "10"), LiveChannel("203", "AR| SSC 1 HD", "10"))
        val m = Match("yk:1", "الدوري السعودي", "الشباب", "الاتفـــــاق", "", "", kickoff, "in", "0", "0", broadcasts = listOf("ثمانية 3"))
        // the panel's guide: ثمانية 2 plays it now, ثمانية 3 something else
        val g = mapOf("201" to listOf(Programme("دوري روشن: الشباب × الاتفاق", kickoff - 10 * 60_000L, kickoff + 110 * 60_000L)),
            "202" to listOf(Programme("دوري روشن: التعاون × أبها", kickoff - 10 * 60_000L, kickoff + 110 * 60_000L)))
        val o = LiveTv.options(m, ch, g, kickoff + 30 * 60_000L)
        assertEquals("guide", o.source)
        assertEquals(listOf("201"), o.channels.map { it.id })
        // no guide: the site's channel
        assertEquals(listOf("202"), LiveTv.options(m, ch, emptyMap(), kickoff + 30 * 60_000L).channels.map { it.id })
        // the guide agrees with the site: the site's way
        val agree = mapOf("202" to listOf(Programme("الشباب ضد الاتفاق", kickoff - 10 * 60_000L, kickoff + 110 * 60_000L)))
        assertEquals("site", LiveTv.options(m, ch, agree, kickoff + 30 * 60_000L).source)
    }

    @Test fun otherLeaguesOtherArabChannels() {
        load()
        val m = match("الهلال", "النصر", "Al Hilal", "Al Nassr")
        assertEquals(listOf("ثمانية 1", "SSC 1"), ChannelHints.channelsFor(m))
        // both carry it: an exact name ("SSC 1") is taken before a network-and-number one ("ثمانية 1" = "Thmanyah 1")
        assertEquals(listOf("111"), LiveTv.carrier(ChannelHints.channelsFor(m), all).map { it.id })
        assertEquals(listOf("112"), LiveTv.carrier(listOf("ثمانية 1"), all).map { it.id })
    }

    @Test fun arabNetworksUnderEverySpelling() {
        for (n in listOf("ثمانية 1", "ثمانيه ١", "THMANYAH 1 HD", "SA| Thmanyah Sports 1", "Thamanyah 1 FHD", "AR: THMANYAH 1 (H.265)")) assertEquals(n, "thmanyah1", LiveTv.aliasKey(n))
        for (n in listOf("SSC 1", "AR| SSC 1 HD", "SSC SPORT 1", "إس إس سي 1", "اس اس سي ١ HD", "KSA| SSC SPORTS 1 1080p")) assertEquals(n, "ssc1", LiveTv.aliasKey(n))
        assertEquals("sscextra1", LiveTv.aliasKey("SSC EXTRA 1 HD"))
        assertEquals("bein4", LiveTv.aliasKey("بي إن سبورت 4"))
        assertEquals("bein4", LiveTv.aliasKey("beIN SPORTS 4 HD"))
        assertEquals("adsports1", LiveTv.aliasKey("أبوظبي الرياضية 1"))
        assertEquals("adsports1", LiveTv.aliasKey("AD SPORTS 1 HD"))
        assertEquals("", LiveTv.aliasKey("MBC 1"))
        assertEquals("", LiveTv.aliasKey("US (Peacock 002) | Goal Rush: Matchweek 13 (2026)"))
    }

    @Test fun theSitesArabicNameFindsTheSubscriptionsLatinOne() {
        val panel = listOf(LiveChannel("1", "SA| THMANYAH 2 HD", ""), LiveChannel("2", "THMANYAH 1 HD", ""), LiveChannel("3", "THMANYAH 1 4K", ""),
            LiveChannel("4", "KSA| SSC SPORT 1", ""), LiveChannel("5", "SSC EXTRA 1", ""))
        assertEquals(listOf("2", "3"), LiveTv.carrier(listOf("ثمانية 1"), panel).map { it.id })
        assertEquals(listOf("1"), LiveTv.carrier(listOf("ثمانية 2"), panel).map { it.id })
        assertEquals(listOf("4"), LiveTv.carrier(listOf("إس إس سي 1"), panel).map { it.id })
        assertEquals(emptyList<String>(), LiveTv.carrier(listOf("ثمانية 3"), panel).map { it.id })
    }

    @Test fun noChannelNamedNothingOffered() {
        load()
        val m = match("Liverpool", "Sunderland", "Liverpool", "Sunderland")
        assertEquals(emptyList<String>(), ChannelHints.channelsFor(m))
        assertEquals(emptyList<String>(), LiveTv.carrier(ChannelHints.channelsFor(m), all).map { it.id })
        // a match the site doesn't list at all
        assertEquals(emptyList<String>(), LiveTv.carrier(ChannelHints.channelsFor(match("Arsenal", "Chelsea", "Arsenal", "Chelsea")), all).map { it.id })
    }

    @Test fun americanNamesNeverMatch() {
        assertEquals(emptyList<String>(), LiveTv.carrier(listOf("Peacock", "ESPN+"), all.filter { it.id != "108" }).map { it.id })
    }

    @Test fun teamNamesAsTheSiteWritesThem() {
        load()
        assertArrayEquals(arrayOf("برشلونة", "أتلتيكو مدريد"), ChannelHints.arabicNames(match("Barcelona", "Atletico Madrid", "Barcelona", "Atletico Madrid")))
        // the feed's order kept when the site lists them the other way round
        assertArrayEquals(arrayOf("أتلتيكو مدريد", "برشلونة"), ChannelHints.arabicNames(match("Atletico Madrid", "Barcelona", "Atletico Madrid", "Barcelona")))
        assertNull(ChannelHints.arabicNames(match("Arsenal", "Chelsea", "Arsenal", "Chelsea")))
    }

    @Test fun sameAnswerEveryTime() {
        load()
        val m = match("Barcelona", "Atletico Madrid", "Barcelona", "Atletico Madrid")
        val a = LiveTv.carrier(ChannelHints.channelsFor(m), all).map { it.id }
        load()
        assertEquals(a, LiveTv.carrier(ChannelHints.channelsFor(m), all.reversed()).map { it.id })
    }
}
