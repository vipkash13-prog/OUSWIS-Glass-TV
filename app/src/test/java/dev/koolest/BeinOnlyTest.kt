package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only beIN SPORTS channels are offered for a match; the feed's American broadcaster names never offer a foreign channel. */
class BeinOnlyTest {
    private val kick = 1_800_000_000_000L
    private val all = listOf(
        LiveChannel("106", "US (Peacock 002) | Goal Rush: Matchweek 13 (2026)", "10"),
        LiveChannel("108", "US| ESPN 2 HD", "10"),
        LiveChannel("104", "FR| beIN SPORTS 1 4K", "10"),
        LiveChannel("101", "AR| beIN SPORTS 1 HD", "10"),
        LiveChannel("102", "beIN SPORTS 2", "10"),
        LiveChannel("109", "SSC 1 HD", "10"),
    )

    @Test fun arabicChannels() {
        assertTrue(LiveMatch.arabic("AR| beIN SPORTS 1 HD"))
        assertTrue(LiveMatch.arabic("beIN SPORTS 2"))
        assertTrue(LiveMatch.arabic("SSC 1 HD"))
        assertFalse(LiveMatch.arabic("US (Peacock 002) | Goal Rush: Matchweek 13 (2026)"))
        assertFalse(LiveMatch.arabic("US| ESPN 2 HD"))
        assertFalse(LiveMatch.arabic("FR| beIN SPORTS 1 4K"))
    }

    @Test fun feedNamesNeverOfferAmericanChannels() {
        val cast = LiveMatch.byBroadcast(listOf("Peacock", "ESPN", "USA Net"), all).filter { LiveMatch.bein(it.name) && LiveMatch.arabic(it.name) }
        assertEquals(emptyList<String>(), cast.map { it.id })
    }

    @Test fun guideOffersOnlyBeinArabicFirst() {
        val live = Programme("Live: Real Madrid vs Barcelona", kick - 15 * 60_000L, kick + 2 * 3600_000L)
        val carrying = setOf("106", "108", "104", "101", "102", "109") // every guide names the match
        val hits = all.filter { LiveMatch.bein(it.name) && it.id in carrying && LiveMatch.carries(live, kick, kick - 3600_000L, "Real Madrid", "ريال مدريد", "Barcelona", "برشلونة") }
        assertEquals(listOf("101", "102"), LiveMatch.dedupe(hits, all).map { it.id })
    }

    @Test fun carrierUnknownBeinToChooseFrom() {
        assertEquals(listOf("101", "102"), LiveMatch.beinChoice(all).map { it.id })
        assertEquals(listOf("104"), LiveMatch.beinChoice(listOf(all[0], all[2])).map { it.id }) // only a foreign copy: still beIN
        assertEquals(emptyList<String>(), LiveMatch.beinChoice(listOf(all[0], all[1])).map { it.id })
    }

    @Test fun sameAnswerEveryTime() {
        assertEquals(LiveMatch.beinChoice(all).map { it.id }, LiveMatch.beinChoice(all.map { LiveChannel(it.id, it.name, it.category) }).map { it.id })
    }
}
