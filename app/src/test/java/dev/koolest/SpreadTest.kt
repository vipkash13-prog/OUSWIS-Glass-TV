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

    /** The site said beIN SPORTS 1; the subscription's guides show the match on beIN SPORTS 5: beIN 5 opens. */
    @Test fun theGuideCorrectsTheSitesNumber() {
        val site = match("ft:1", "Nottingham Forest", "Brighton")
        val g = mapOf("1" to prog("Manchester United vs Coventry"), "5" to prog("Nottingham Forest vs Brighton"))
        val wrong = Match("ft:1", "الدوري الإنجليزي", "Nottingham Forest", "Brighton", "", "", kick, "pre", "", "",
            homeEn = "Nottingham Forest", awayEn = "Brighton", broadcasts = listOf("beIN SPORTS 1"))
        // (Yallakora's own card: its key starts with yk:)
        val yk = Match("yk:9", wrong.competition, wrong.home, wrong.away, "", "", kick, "pre", "", "", homeEn = wrong.homeEn, awayEn = wrong.awayEn, broadcasts = wrong.broadcasts)
        val o = LiveTv.options(yk, panel, g, kick)
        assertEquals("guide" to "5", o.source to o.channels[0].id)
        // with no guide naming it, the site's number stands
        assertEquals("1", LiveTv.options(yk, panel, emptyMap(), kick).channels[0].id)
        assertEquals(site.key, "ft:1")
    }

    /** Kooora's «Starz Play App» (a platform): STC's and STARZPLAY's sports channels, never a section heading. */
    @Test fun aPlatformIsItsSportsChannels() {
        val p = listOf(LiveChannel("1", "##### STARZPLAY SPORT F #####", "SPORT 4K"), LiveChannel("2", "SPO: STC 1 ᴿᴬᵂ", "SPORT 4K"),
            LiveChannel("3", "SPO: STC 2 ᴿᴬᵂ", "SPORT 4K"), LiveChannel("4", "STARZPLAY SPORTS 1", "Sports"))
        val frosinone = match("yk:5", "Frosinone", "Inter")
        assertEquals("2", LiveTv.platform("Starz Play App", frosinone, p, emptyMap(), kick)!![0].id)
        assertEquals("2", LiveTv.platform("stc tv", frosinone, p, emptyMap(), kick)!![0].id)
        // its guide names the match on STC 2: that one
        assertEquals("3", LiveTv.platform("Starz Play App", frosinone, p, mapOf("3" to prog("Frosinone vs Inter")), kick)!![0].id)
        // only STARZPLAY's channel in the subscription: it
        assertEquals("4", LiveTv.platform("Starz Play App", frosinone, p.filter { it.id == "1" || it.id == "4" }, emptyMap(), kick)!![0].id)
    }

    @Test fun theNetworksChannelsForThePlayer() {
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), LiveTv.familyChannels("bein", panel).map { it.id })
        assertEquals("bein", LiveTv.family("AR| beIN SPORTS 5 HD"))
    }
}
