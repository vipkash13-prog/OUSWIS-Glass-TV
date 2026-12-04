package dev.koolest

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.zip.GZIPInputStream

/**
 * Kooora's broadcast schedule («جدول البث»), the real page as the site served it on 4 December 2026 (sha256
 * 1cb1acd8…), and a match's channel through it: Yallakora's first, then Kooora's «where to watch», then the rights.
 */
class KoooraTest {
    private val html = GZIPInputStream(javaClass.getResourceAsStream("/kooora-schedule.html.gz")!!).readBytes().toString(Charsets.UTF_8)
    private val rows = ChannelHints.parseKooora(html)

    // the viewer's panel: STC's two sections, and an Abu Dhabi Sports channel
    private val panel = listOf(
        LiveChannel("11", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "hevc"), LiveChannel("12", "STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ", "hevc"),
        LiveChannel("21", "STC: STC TV SPORTS 1 ᴴᴰ", "hd"), LiveChannel("22", "STC: STC TV SPORTS 2 ᴴᴰ", "hd"),
        LiveChannel("23", "STC: STARZPLAY SPORTS 1 ᴴᴰ", "hd"), LiveChannel("24", "STC: THMANYAH 1 ᴴᴰ", "hd"),
        LiveChannel("31", "AR| AD SPORTS 1 HD", "sports"))

    private fun match(home: String, away: String, competition: String, at: String) =
        Match("yk:k", competition, home, away, "", "", Instant.parse(at).toEpochMilli(), "pre", "", "")

    @After fun clear() = ChannelHints.setRowsForTest(emptyList<ChannelHints.Row>())

    @Test fun theSchedulePageIsRead() {
        assertTrue("events: ${rows.size}", rows.size >= 50)
        val roma = rows.first { it.home == "بولونيا" && it.away == "روما" }
        assertEquals("2026-12-04T19:45:00.000Z", roma.time)
        assertEquals("2026-12-04", roma.day)
        assertTrue(roma.channel, roma.channel.startsWith("stc tv / starzplay / "))
        val ajman = rows.first { it.home == "عجمان" && it.away == "يونايتد" }
        assertEquals("Abu Dhabi Sports 1 / starzplay / Dubai Sport 1", ajman.channel)
        // nothing from the page's other parts (its featured carousel of later dates)
        assertTrue(rows.none { it.day.startsWith("2027") })
    }

    @Test fun romaOpensOnStcTvThroughKooora() {
        ChannelHints.setRowsForTest(rows)
        // Yallakora writes them «روما × بولونيا»: Kooora's order is the other way round
        val m = match("روما", "بولونيا", "الدوري الإيطالي", "2026-12-04T19:45:00Z")
        assertEquals(listOf("stc tv", "starzplay"), ChannelHints.koooraFor(m).take(2))
        val o = LiveTv.options(m, panel, emptyMap(), 0L)
        assertEquals("kooora" to listOf("21", "11"), o.source to o.channels.map { it.id })
        // without STC TV in the subscription: Kooora's next platform, STARZPLAY (its number 1)
        val o2 = LiveTv.options(m, panel.filter { "STC TV" !in it.name }, emptyMap(), 0L)
        assertEquals("kooora" to listOf("23", "12"), o2.source to o2.channels.map { it.id })
    }

    /** The viewer's log (4 December): GOBX's copy was chosen over STC's own, and a Thmanyah PPV channel over THMANYAH 1. */
    @Test fun stcsOwnSectionFirstAndNoPayPerViewUnlessItsGuideSaysSo() {
        ChannelHints.setRowsForTest(rows)
        val stc = listOf(
            LiveChannel("41", "GOBX: STC SPORT 1", "GOBX SPORTS"),
            LiveChannel("11", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "STC EXCLUSIVE ʰᵉᵛᶜ"),
            LiveChannel("21", "STC: STC TV SPORTS 1 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"))
        val roma = match("روما", "بولونيا", "الدوري الإيطالي", "2026-12-04T19:45:00Z")
        assertEquals(listOf("21", "11", "41"), LiveTv.options(roma, stc, emptyMap(), 0L).channels.map { it.id })
        // without STC's sections: the other copy
        assertEquals(listOf("41"), LiveTv.options(roma, stc.take(1), emptyMap(), 0L).channels.map { it.id })

        val thmanyah = listOf(LiveChannel("51", "◉: THMANYAH MINASA PPV 38", "EVENTS"), LiveChannel("52", "STC: THMANYAH.1 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"),
            LiveChannel("53", "STC: THMANYAH.2 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"))
        val saudi = Match("yk:s", "الدوري السعودي", "الخليج", "الاتحاد", "", "", Instant.parse("2026-12-04T12:55:00Z").toEpochMilli(), "pre", "", "",
            broadcasts = listOf("ثمانية"))
        assertEquals(listOf("52"), LiveTv.options(saudi, thmanyah, emptyMap(), 0L).channels.map { it.id })
        // the PPV channel only when its own guide names the match
        val kick = Instant.parse("2026-12-04T12:55:00Z").toEpochMilli()
        val guide = mapOf("51" to listOf(Programme("Al Khaleej vs Al Ittihad", kick - 10 * 60_000L, kick + 120 * 60_000L)))
        val m2 = Match("yk:s", "الدوري السعودي", "الخليج", "الاتحاد", "", "", kick, "pre", "", "", "Al Khaleej", "Al Ittihad", listOf("ثمانية"))
        assertEquals(listOf("51"), LiveTv.options(m2, thmanyah, guide, kick).channels.map { it.id })

        // and the third name in the log: «◉: beIN Sp⚽rts 3» is beIN SPORTS 3
        val bein = Match("yk:b", "الدوري الإسباني", "ألافيس", "إسبانيول", "", "", kick, "pre", "", "", broadcasts = listOf("beIN SPORTS 3"))
        assertEquals(listOf("61"), LiveTv.options(bein, listOf(LiveChannel("61", "◉: beIN Sp⚽rts 3", "")), emptyMap(), 0L).channels.map { it.id })
    }

    @Test fun theCardsShortArabicNamesAndKooorasCrests() {
        assertEquals("ثمانية ١", LiveTv.shortArabic("SA| THMANYAH 1 HD"))
        assertEquals("ثمانية ١", LiveTv.shortArabic("ثمانية 1"))
        assertEquals("بي إن سبورت ١", LiveTv.shortArabic("beIN SPORTS 1"))
        assertEquals("بي إن سبورت ماكس ٢", LiveTv.shortArabic("beIN SPORTS MAX 2"))
        assertEquals("إس تي سي ١", LiveTv.shortArabic("STC: STC TV SPORTS 1 ᴴᴰ"))
        assertEquals("ستارز بلاي ١", LiveTv.shortArabic("STARZPLAY SPORTS 1"))
        assertEquals("أبوظبي الرياضية ٧", LiveTv.shortArabic("AD Sports 7"))
        assertEquals("Some Channel", LiveTv.shortArabic("Some Channel"))
        // Kooora's crests, in the match's own order (Kooora writes «بولونيا ضد روما», Yallakora «روما × بولونيا»)
        ChannelHints.setRowsForTest(rows)
        val r = rows.first { it.home == "بولونيا" && it.away == "روما" }
        assertTrue(r.homeLogo, r.homeLogo.startsWith("https://cdn.sportfeeds.io/") && r.homeLogo.endsWith(".png"))
        val logos = ChannelHints.koooraLogos(match("روما", "بولونيا", "الدوري الإيطالي", "2026-12-04T19:45:00Z"))!!
        assertEquals(listOf(r.awayLogo, r.homeLogo), logos.toList())
    }

    /** Al Ahli × Al Faisaly on THMANYAH 2 (4 December): Kooora writes «Thmanyah» alone, so the number came from nowhere. */
    @Test fun aNetworkWithoutItsNumberIsGuessedAndNeverTwiceAtOnce() {
        val panel = listOf(LiveChannel("71", "SA| THMANYAH 1 HD", ""), LiveChannel("72", "SA| THMANYAH 2 HD", ""), LiveChannel("73", "SA| THMANYAH 3 HD", ""))
        val kick = Instant.parse("2026-12-04T15:15:00Z").toEpochMilli()
        fun row(home: String, away: String) = ChannelHints.Row(ChannelHints.KOOORA, "2026-12-04", home, away, "Thmanyah").apply { time = "2026-12-04T15:15:00.000Z" }
        ChannelHints.setRowsForTest(listOf(row("الأهلي", "الفيصلي"), row("القادسية", "الفيحاء")))
        val ahli = Match("yk:a", "الدوري السعودي", "الأهلي", "الفيصلي", "", "", kick, "pre", "", "", "Al-Ahli Jeddah", "Al Faisaly")
        val qadsiah = Match("yk:q", "الدوري السعودي", "القادسية", "الفيحاء", "", "", kick, "pre", "", "", "Al Qadsiah", "Al Fayha")
        // no guide: number 1, guessed
        val o = LiveTv.options(ahli, panel, emptyMap(), 0L)
        assertEquals(Triple("kooora", listOf("71"), true), Triple(o.source, o.channels.map { it.id }, o.guessed))
        // the two at the same time never on one number
        val out = hashMapOf(ahli.key to o, qadsiah.key to LiveTv.options(qadsiah, panel, emptyMap(), 0L))
        LiveTv.spread(listOf(ahli, qadsiah), out, panel)
        assertEquals(setOf("71", "72"), out.values.map { it.channels[0].id }.toSet())
        assertTrue(out.values.all { it.guessed })
        // the guide names the match on THMANYAH 2 («Al Ahli vs Al Faisaly»): that one, confirmed
        val guide = mapOf("72" to listOf(Programme("Al Ahli vs Al Faisaly", kick - 15 * 60_000L, kick + 120 * 60_000L)))
        val g = LiveTv.options(ahli, panel, guide, kick)
        assertEquals(Triple(listOf("72"), false, true), Triple(g.channels.map { it.id }, g.guessed, g.sure))
        // the guide's names: with or without the city, with or without the Arabic article
        assertTrue(LiveMatch.sameMatch("Al Ahli vs Al Faisaly", "Al-Ahli Jeddah", "الأهلي", "Al Faisaly", "الفيصلي"))
        assertTrue(LiveMatch.sameMatch("أهلي جدة × الفيصلي", "", "الأهلي", "", "الفيصلي"))
        assertEquals(listOf("71", "72", "73"), LiveTv.familyChannels("thmanyah", panel).map { it.id })
    }

    @Test fun aNumberedPlatformIsThatChannel() {
        ChannelHints.setRowsForTest(rows)
        val o = LiveTv.options(match("عجمان", "يونايتد", "الدوري الإماراتي", "2026-12-04T12:45:00Z"), panel, emptyMap(), 0L)
        assertEquals("kooora" to listOf("31"), o.source to o.channels.map { it.id })
    }

    @Test fun yallakorasChannelStaysFirstAndTheRightsLast() {
        ChannelHints.setRowsForTest(rows)
        val m = Match("yk:k", "الدوري الإيطالي", "روما", "بولونيا", "", "", Instant.parse("2026-12-04T19:45:00Z").toEpochMilli(), "pre", "", "",
            broadcasts = listOf("STARZPLAY SPORTS 1"))
        assertEquals("site" to listOf("23", "12"), LiveTv.options(m, panel, emptyMap(), 0L).let { it.source to it.channels.map { c -> c.id } })
        // the same teams on another day: not Kooora's match, so the rights holder
        val later = match("روما", "بولونيا", "الدوري الإيطالي", "2026-12-20T19:45:00Z")
        assertEquals("rights", LiveTv.options(later, panel, emptyMap(), 0L).source)
        assertEquals("alkass5", LiveTv.aliasKey("ALKASS Five"))
    }
}
