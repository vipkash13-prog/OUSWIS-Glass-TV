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

    @Test fun otherLeaguesOtherArabChannels() {
        load()
        val m = match("الهلال", "النصر", "Al Hilal", "Al Nassr")
        assertEquals(listOf("ثمانية 1", "SSC 1"), ChannelHints.channelsFor(m))
        assertEquals(listOf("111"), LiveTv.carrier(ChannelHints.channelsFor(m), all).map { it.id }) // "ثمانية 1" isn't in the subscription under that name: SSC 1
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
