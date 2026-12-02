package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The channels a match gets, held fixed: the answer preview 23 gave (the build that opened the right channel on the TV).
 * A change to the search (speed, saved copies) must not change it.
 */
class MatchChoiceTest {
    private val kick = 1_800_000_000_000L
    private val now = kick - 3600_000L
    private val all = listOf(
        LiveChannel("106", "US (Peacock 002) | Goal Rush: Matchweek 13 (2026)", "10"),
        LiveChannel("107", "US (Peacock 027) | Goal Rush: Matchweek 14 (2026)", "10"),
        LiveChannel("104", "FR| beIN SPORTS 1 4K", "10"),
        LiveChannel("101", "AR| beIN SPORTS 1 HD", "10"),
        LiveChannel("102", "beIN SPORTS 2", "10"),
        LiveChannel("108", "SSC 1 HD", "10"),
    )
    private val real = Match("esp.1:1", "الدوري الإسباني", "ريال مدريد", "برشلونة", "", "", kick, "pre", "", "",
        "Real Madrid", "Barcelona", listOf("Peacock", "ESPN+"))
    private fun at(title: String, from: Long = kick - 15 * 60_000L, to: Long = kick + 2 * 3600_000L) = listOf(Programme(title, from, to))
    private val guides = mapOf(
        "106" to at("Goal Rush: Matchweek 13"),
        "107" to at("Highlights: Real Madrid vs Barcelona"),
        "104" to at("Live: Real Madrid vs Barcelona"),
        "101" to at("Live: Real Madrid vs Barcelona"),
        "102" to at("Real Madrid vs Barcelona (R)", kick + 6 * 3600_000L, kick + 8 * 3600_000L),
        "108" to at("Al Hilal vs Al Nassr"),
    )

    @Test fun theGuideDecidesBeInFirstNoAmericanChannel() {
        val o = LiveTv.choose(all, guides, real, now, null, null)
        assertEquals("guide", o.source)
        assertEquals(listOf("101"), o.channels.map { it.id })
    }

    @Test fun sameAnswerEveryTimeAndFromACopyOfTheGuides() {
        val first = LiveTv.choose(all, guides, real, now, null, null)
        // the saved copy: the same channels and programmes, read back as new objects
        val copy = guides.mapValues { (_, ps) -> ps.map { Programme(String(it.title.toCharArray()), it.start, it.end) } }
        val again = LiveTv.choose(all.map { LiveChannel(it.id, it.name, it.category) }, copy, real, now, null, null)
        assertEquals(first.source, again.source)
        assertEquals(first.channels.map { it.id }, again.channels.map { it.id })
    }

    @Test fun twoChannelsCarryingItBothOfferedArabicFirst() {
        val g = guides + ("102" to at("beIN: Barcelona - Real Madrid"))
        assertEquals(listOf("101", "102"), LiveTv.choose(all, g, real, now, null, null).channels.map { it.id })
    }

    @Test fun theViewersPickForThisMatchComesFirst() {
        val o = LiveTv.choose(all, guides, real, now, LiveChannel("102", "beIN SPORTS 2", ""), null)
        assertEquals("pick" to listOf("102"), o.source to o.channels.map { it.id })
    }
}
