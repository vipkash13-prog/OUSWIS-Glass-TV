package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nottingham Forest × Brighton was on beIN SPORTS 5 while the app opened beIN SPORTS 1, which showed Manchester United ×
 * Coventry at the same time: two matches at the same time never get one channel.
 */
class SpreadTest {
    private val kick = 1_800_000_000_000L
    private val panel = (1..6).map { LiveChannel("$it", "AR| beIN SPORTS $it HD", "Sports") }
    private fun match(key: String, h: String, a: String, at: Long = kick) =
        Match(key, "الدوري الإنجليزي", h, a, "", "", at, "pre", "", "", homeEn = h, awayEn = a)
    private val forest = match("yk:1", "Nottingham Forest", "Brighton")
    private val united = match("yk:2", "Manchester United", "Coventry")
    private fun opts() = HashMap<String, LiveTv.Options>().apply {
        put(forest.key, LiveTv.Options(listOf(panel[0]), "site", true, listOf("beIN SPORTS 1"), "yallakora"))
        put(united.key, LiveTv.Options(listOf(panel[0]), "site", true, listOf("beIN SPORTS 1"), "yallakora"))
    }
    private fun prog(t: String) = listOf(Programme(t, kick - 10 * 60_000L, kick + 110 * 60_000L))

    @Test fun theGuidesSettleIt() {
        val out = opts()
        val g = mapOf("1" to prog("Manchester United vs Coventry"), "5" to prog("Nottingham Forest vs Brighton"))
        LiveTv.spread(listOf(forest, united), out, panel, g, kick)
        assertEquals("1", out[united.key]!!.channels[0].id)
        assertFalse(out[united.key]!!.guessed)
        assertEquals("guide" to "5", out[forest.key]!!.source to out[forest.key]!!.channels[0].id)
        assertFalse(out[forest.key]!!.guessed)
    }

    @Test fun unsettledBothAreMarkedAndNeverShareOneChannel() {
        val out = opts()
        LiveTv.spread(listOf(forest, united), out, panel, emptyMap(), kick)
        val a = out[forest.key]!!; val b = out[united.key]!!
        assertTrue(a.guessed && b.guessed)
        assertTrue(a.channels[0].id != b.channels[0].id)
    }

    @Test fun matchesAtOtherTimesKeepTheirChannel() {
        val later = match("yk:3", "Arsenal", "Chelsea", kick + 3 * 3600_000L)
        val out = opts().apply { remove(united.key); put(later.key, LiveTv.Options(listOf(panel[0]), "site", true, listOf("beIN SPORTS 1"))) }
        LiveTv.spread(listOf(forest, later), out, panel, emptyMap(), kick)
        assertEquals(listOf("1", "1"), listOf(out[forest.key]!!.channels[0].id, out[later.key]!!.channels[0].id))
        assertFalse(out[forest.key]!!.guessed || out[later.key]!!.guessed)
    }

    @Test fun theNetworksChannelsForThePlayer() {
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), LiveTv.familyChannels("bein", panel).map { it.id })
        assertEquals("bein", LiveTv.family("AR| beIN SPORTS 5 HD"))
    }
}
