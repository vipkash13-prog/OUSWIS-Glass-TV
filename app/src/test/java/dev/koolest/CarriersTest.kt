package dev.koolest

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The broadcasters' table and each match's own channel, checked against the subscription's guides (10 December:
 * Juventus opened on «M: STARZPLAY SPORT», a section, whose channel was showing rugby).
 */
class CarriersTest {
    private val kick = 1_800_000_000_000L
    private fun match(key: String, comp: String, h: String, a: String, site: String = "", at: Long = kick) =
        Match(key, comp, h, a, "", "", at, "pre", "", "", homeEn = h, awayEn = a, broadcasts = listOfNotNull(site.ifEmpty { null }))
    private fun on(t: String, from: Long = kick - 10 * 60_000L, to: Long = kick + 110 * 60_000L) = listOf(Programme(t, from, to))

    @org.junit.Before fun noSites() { ChannelHints.setRowsForTest(emptyList<ChannelHints.Row>()) }

    @After fun reset() { Carriers.overrides = emptyMap(); LiveTv.alive = null; LiveTv.probeHere.set(false) }

    @Test fun theTable() {
        assertEquals(listOf("thmanyah"), Carriers.forCompetition("دوري روشن السعودي"))
        assertEquals(listOf("thmanyah"), Carriers.forCompetition("كأس الملك"))
        assertEquals(listOf("thmanyah"), Carriers.forCompetition("كأس السوبر السعودي"))
        for (c in listOf("الدوري الإنجليزي", "الدوري الإسباني", "الدوري الفرنسي", "دوري أبطال أوروبا", "دوري أبطال آسيا للنخبة", "دوري أبطال آسيا 2", "كأس العالم"))
            assertEquals(c, listOf("bein"), Carriers.forCompetition(c))
        assertEquals(listOf("stctv", "starzplay"), Carriers.forCompetition("الدوري الإيطالي"))
        assertEquals(listOf("mbcaction", "shahid"), Carriers.forCompetition("الدوري الألماني"))
        assertTrue(Carriers.forCompetition("كأس العالم للأندية").isEmpty())
        assertTrue(Carriers.forCompetition("تصفيات كأس العالم - آسيا").isEmpty())
        // changed in Settings: the new season's rights
        Carriers.overrides = mapOf("germany" to listOf("bein"), "italy" to emptyList())
        assertEquals(listOf("bein"), Carriers.forCompetition("الدوري الألماني"))
        assertTrue(Carriers.forCompetition("الدوري الإيطالي").isEmpty())
        assertEquals(listOf("beIN SPORTS 1"), SiteMatches.rightsChannels("الدوري الألماني"))
        Carriers.overrides = emptyMap()
        assertEquals(listOf("MBC ACTION", "SHAHID SPORT 1"), SiteMatches.rightsChannels("الدوري الألماني"))
        assertEquals(listOf("stctv", "starzplay"), Carriers.parse("stctv, STARZPLAY,nothing"))
    }

    /** Every way the viewer's subscription writes the six broadcasters' channels. */
    @Test fun theSixUnderEverySpelling() {
        val want = mapOf(
            "THMANYAH.1" to "thmanyah1", "STC: THMANYAH.2 ᴴᴰ" to "thmanyah2", "SA| THMANYAH 1 HD" to "thmanyah1",
            "beIN SPORTS 3" to "bein3", "AR| beIN SPORTS 5 HD" to "bein5", "◉: beIN Sp⚽rts 3" to "bein3",
            "STC: STC TV SPORTS 1" to "stctv1", "STC: STC TV SPORTS 2 ʰᵉᵛᶜ" to "stctv2", "SPO: STC 1" to "stctv1", "SPO: STC 1 ᴿᴬᵂ" to "stctv1",
            "STARZPLAY SPORTS 1" to "starzplay1", "STC: STARZPLAY SPORTS 2 ᴴᴰ" to "starzplay2", "M: STARZPLAY SPORT" to "starzplay",
            "SHAHID SPORT 1" to "shahid1", "F: SHAHID SPORT 2 ʰᵉᵛᶜ" to "shahid2", "MBC ACTION" to "mbcaction", "MBC ACTION ᴴᴰ" to "mbcaction")
        for ((n, k) in want) assertEquals(n, k, LiveTv.aliasKey(n))
        assertEquals("", LiveTv.aliasKey("MBC 1"))
        assertEquals("إم بي سي أكشن", LiveTv.shortArabic("MBC ACTION ᴴᴰ"))
    }

    @Test fun whatAGuideShows() {
        val juve = match("yk:1", "الدوري الإيطالي", "Juventus", "Roma")
        assertEquals(Carriers.OTHER_SPORT, Carriers.status(on("Rugby: Italy v France"), juve, kick).first)
        assertEquals(Carriers.OTHER_MATCH, Carriers.status(on("Serie A: Lazio vs Napoli"), juve, kick).first)
        assertEquals(Carriers.CARRIES, Carriers.status(on("Serie A: Juventus vs Roma"), juve, kick).first)
        assertEquals(Carriers.UNKNOWN, Carriers.status(on("STARZPLAY SPORTS - Live"), juve, kick).first)
        assertEquals(Carriers.UNKNOWN, Carriers.status(emptyList(), juve, kick).first)
        // a programme long over says nothing about the match's time
        assertEquals(Carriers.UNKNOWN, Carriers.status(on("Rugby", kick - 5 * 3600_000L, kick - 3 * 3600_000L), juve, kick).first)
    }

    /**
     * Juventus × Roma: Kooora names the platform; «M: STARZPLAY SPORT» is a section's name (with its own channels)
     * and its first channel shows rugby. Its channel whose guide names the match opens.
     */
    @Test fun aSectionIsNoChannelAndRugbyIsNoMatch() {
        val sec = "M: STARZPLAY SPORT"
        val panel = listOf(
            LiveChannel("1", "M: STARZPLAY SPORT", sec), LiveChannel("2", "M: SPORT 1", sec), LiveChannel("3", "M: SPORT 2", sec),
            LiveChannel("4", "##### STARZPLAY #####", "SPORT"), LiveChannel("5", "STARZPLAY SPORTS 1", "SPORT"), LiveChannel("6", "STARZPLAY SPORTS 2", "SPORT"))
        assertEquals(setOf("1", "4"), LiveTv.headings(panel))
        val juve = match("yk:1", "الدوري الإيطالي", "Juventus", "Roma", site = "STARZPLAY")
        val g = mapOf("1" to on("Rugby: Italy v France"), "2" to on("Rugby: Italy v France"), "5" to on("Serie A: Lazio vs Napoli"),
            "3" to on("Serie A: Juventus vs Roma"))
        val o = LiveTv.options(juve, panel, g, kick)
        assertEquals(listOf("3"), o.channels.map { it.id })
        assertFalse(o.guessed)
        assertTrue(o.trace, "رياضة أخرى" in o.trace && "يعرض غيرها" in o.trace)
        // no guide names it: the nearest of its channels that shows nothing else (never the section, never rugby)
        val g2 = mapOf("1" to on("Rugby"), "2" to on("Rugby: Italy v France"), "5" to on("Serie A: Lazio vs Napoli"))
        val o2 = LiveTv.options(juve, panel, g2, kick)
        assertEquals("6", o2.channels[0].id)
        assertTrue(o2.guessed)
    }

    /** The site's number, confirmed by its guide: sure, the card writes it with its number. */
    @Test fun theSitesNumberConfirmed() {
        val panel = (1..4).map { LiveChannel("$it", "AR| beIN SPORTS $it HD", "Sports") }
        val m = match("yk:2", "الدوري الإنجليزي", "Arsenal", "Chelsea", site = "beIN SPORTS 3")
        val o = LiveTv.options(m, panel, mapOf("3" to on("Premier League: Arsenal v Chelsea")), kick)
        assertEquals("site" to "3", o.source to o.channels[0].id)
        assertFalse(o.guessed)
        // its guide shows another match: the network's channel whose guide names it
        val o2 = LiveTv.options(m, panel, mapOf("3" to on("Liverpool v Everton"), "2" to on("Arsenal v Chelsea")), kick)
        assertEquals("guide" to "2", o2.source to o2.channels[0].id)
        // named without a number and no guide says: the network's number 1, not sure
        val bare = match("yk:3", "الدوري الإنجليزي", "Arsenal", "Chelsea", site = "beIN SPORTS")
        val o3 = LiveTv.options(bare, panel, emptyMap(), kick)
        assertEquals("1", o3.channels[0].id)
        assertTrue(o3.guessed)
    }

    /** Not announced: the table's broadcaster, each of the six; its channel whose guide names the match. */
    @Test fun eachBroadcasterByTheTable() {
        val panel = listOf(
            LiveChannel("11", "THMANYAH.1", "STC EXCLUSIVE ᴴᴰ"), LiveChannel("12", "THMANYAH.2", "STC EXCLUSIVE ᴴᴰ"),
            LiveChannel("21", "AR| beIN SPORTS 1 HD", "beIN"), LiveChannel("22", "AR| beIN SPORTS 2 HD", "beIN"),
            LiveChannel("31", "STARZPLAY SPORTS 1", "STARZ"), LiveChannel("41", "STC: STC TV SPORTS 1 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"),
            LiveChannel("42", "STC: STC TV SPORTS 2 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"),
            LiveChannel("51", "MBC ACTION ᴴᴰ", "MBC"), LiveChannel("61", "SHAHID SPORT 1", "SHAHID"), LiveChannel("62", "SHAHID SPORT 2 ʰᵉᵛᶜ", "SHAHID"))
        fun pick(comp: String, h: String, a: String, g: Map<String, List<Programme>>) = LiveTv.options(match("yk:" + h, comp, h, a), panel, g, kick)
        assertEquals("12", pick("الدوري السعودي", "Al Hilal", "Al Nassr", mapOf("11" to on("Al Ahli vs Al Fateh"), "12" to on("Al Hilal vs Al Nassr"))).channels[0].id)
        assertEquals("22", pick("الدوري الإسباني", "Barcelona", "Sevilla", mapOf("22" to on("Barcelona vs Sevilla"))).channels[0].id)
        assertEquals("31", pick("الدوري الإيطالي", "Juventus", "Roma", mapOf("31" to on("Juventus vs Roma"), "41" to on("Lazio vs Napoli"))).channels[0].id)
        assertEquals("42", pick("الدوري الإيطالي", "Milan", "Inter", mapOf("42" to on("Milan vs Inter"))).channels[0].id)
        assertEquals("51", pick("الدوري الألماني", "Bayern", "Dortmund", mapOf("51" to on("Bayern vs Dortmund"))).channels[0].id)
        assertEquals("62", pick("الدوري الألماني", "Leipzig", "Freiburg", mapOf("62" to on("Leipzig vs Freiburg"), "51" to on("Bayern vs Dortmund"))).channels[0].id)
        // none in the table and none named: nothing
        assertTrue(pick("كأس العالم للأندية", "Al Ain", "Wydad", emptyMap()).channels.isEmpty())
        // every channel of the broadcaster shows something else: nothing opens, and the reason
        val all = pick("الدوري الألماني", "Mainz", "Bochum", mapOf("51" to on("Bayern vs Dortmund"), "61" to on("Tennis: Final"), "62" to on("Leipzig vs Freiburg")))
        assertEquals("rejected", all.source)
        assertTrue(all.channels.isEmpty())
    }

    /** A copy that doesn't answer is left; a channel none of whose copies answers is left too. */
    @Test fun aDeadChannelIsLeft() {
        val panel = listOf(LiveChannel("61", "SHAHID SPORT 1 HD", "SHAHID"), LiveChannel("63", "F: SHAHID SPORT 1 SD", "SHAHID"),
            LiveChannel("62", "SHAHID SPORT 2", "SHAHID"))
        val m = match("yk:9", "الدوري الألماني", "Leipzig", "Freiburg")
        LiveTv.alive = { ch -> ch.id != "61" }
        // (checked only where every match's channel is worked out ahead: a press never waits on a stream)
        assertEquals(listOf("61", "63"), LiveTv.options(m, panel, mapOf("61" to on("Leipzig vs Freiburg")), kick).channels.map { it.id })
        LiveTv.probeHere.set(true)
        val o = LiveTv.options(m, panel, mapOf("61" to on("Leipzig vs Freiburg")), kick)
        assertEquals(listOf("63"), o.channels.map { it.id })
        LiveTv.alive = { ch -> ch.id == "62" }
        val o2 = LiveTv.options(m, panel, mapOf("61" to on("Leipzig vs Freiburg")), kick)
        assertEquals(listOf("62"), o2.channels.map { it.id })
        assertTrue(o2.guessed)
        assertTrue(o2.trace, "لا تعمل" in o2.trace)
        // a server that doesn't answer (null): never dead
        LiveTv.alive = { null }
        assertEquals(listOf("61", "63"), LiveTv.options(m, panel, mapOf("61" to on("Leipzig vs Freiburg")), kick).channels.map { it.id })
        // and far from the kickoff (more than 35 minutes): nothing is checked
        var asked = 0
        LiveTv.alive = { asked++; false }
        LiveTv.options(m, panel, mapOf("61" to on("Leipzig vs Freiburg")), kick - 3 * 3600_000L)
        assertEquals(0, asked)
    }

    /** Kooora's «beIN SPORTS CONNECT» (a platform) once opened «BEIN OD FILMS»: films are no match's channel. */
    @Test fun aPlatformIsNoChannelAndFilmsAreNoSport() {
        val panel = listOf(LiveChannel("1", "BEIN OD FILMS 1", "beIN"), LiveChannel("2", "AR| beIN SPORTS 1 HD", "beIN"),
            LiveChannel("3", "AR| beIN SPORTS 2 HD", "beIN"), LiveChannel("4", "beIN SPORTS CONNECT", "beIN"))
        for (n in listOf("BEIN OD FILMS 1", "beIN MOVIES 2", "beIN DRAMA", "SHAHID VOD 1", "MBC ACTION ON DEMAND")) assertEquals(n, "", LiveTv.aliasKey(n))
        val m = match("yk:c", "الدوري الإنجليزي", "Arsenal", "Chelsea")
        assertEquals("2", LiveTv.platform("beIN SPORTS CONNECT", m, panel, emptyMap(), kick)!![0].id)
        assertEquals("3", LiveTv.platform("beIN SPORTS CONNECT", m, panel, mapOf("3" to on("Arsenal vs Chelsea")), kick)!![0].id)
        assertTrue(LiveTv.carrier(listOf("beIN SPORTS CONNECT"), panel).isEmpty())
        assertTrue(LiveTv.platformName("beIN SPORTS CONNECT") && LiveTv.platformName("Starz Play App"))
        // the table's nearest channel, to open before the guides say
        assertEquals("2", LiveTv.nearest(listOf("bein"), panel)[0].id)
        assertTrue(LiveTv.nearest(listOf("thmanyah"), panel).isEmpty())
    }

    /** Two matches at the same time never on one channel, even when one guide names both. */
    @Test fun neverOneChannelForTwoMatchesAtOnce() {
        val panel = (1..4).map { LiveChannel("$it", "AR| beIN SPORTS $it HD", "Sports") }
        val a = match("yk:a", "الدوري الإنجليزي", "Arsenal", "Chelsea", site = "beIN SPORTS 1")
        val b = match("yk:b", "الدوري الإنجليزي", "Liverpool", "Everton", site = "beIN SPORTS 1", at = kick + 30 * 60_000L)
        val g = mapOf("1" to on("Arsenal vs Chelsea") + on("Liverpool vs Everton"))
        val out = HashMap<String, LiveTv.Options>()
        for (m in listOf(a, b)) out[m.key] = LiveTv.options(m, panel, g, kick)
        LiveTv.spread(listOf(a, b), out, panel, g, kick)
        assertEquals("1", out[a.key]!!.channels[0].id)
        assertTrue(out[b.key]!!.channels[0].id != "1")
        assertTrue(out[b.key]!!.guessed)
    }
}
