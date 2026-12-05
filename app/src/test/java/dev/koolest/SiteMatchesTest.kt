package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneOffset

/** The match list from Yallakora's own cards (markup as the site serves it, 3 December 2026). */
class SiteMatchesTest {
    private fun item(id: String, cls: String, channel: String, home: String, away: String, time: String, a: String = "-", b: String = "-") = """
        <div liveScoreMatchId="$id" class="item $cls liItem"><a href="/ksa-league/3040/match/$id/x" title="تفاصيل المباراة"><div class="allData">
        ${if (channel.isEmpty()) "" else "<div class=\"channel icon-channel\">$channel</div>"}
        <div class="topData"><div class="date">الأسبوع الرابع عشر
        </div><div class="matchStatus"><span>لم تبدأ</span></div></div>
        <div class="teamCntnr"><div class="teamsData"><div class="teams teamA">
        <img src="https://mediayk.gemini.media/img/yallakora/iosteams/120\2025\10\22\hilal icon (1).webp" onerror="x" alt="$home" loading="lazy" width="24" height="24" />
        <p>$home</p></div><div class="MResult"><span class="score">$a</span><span>-</span><span class="score">$b</span><span class="time">$time</span></div>
        <div class="teams teamB"><p>$away</p></div></div></div></div></a></div>"""

    private val page = """<section class="mtchCntrContainer maxWidth">
        <div class="3071 matchCard matchesList"><div class="title"><a class="tourTitle" href="/t"><h2>
        كأس العالم تحت 17 عاما
        </h2></a></div><div class="ul">${item("115109", "future", "الكأس 3", "إيطاليا", "بلجيكا", "15:00")}</div></div>
        <div class="3040 matchCard matchesList"><div class="title"><a class="tourTitle" href="/t"><h2>
        الدوري السعودي
        </h2></a></div><div class="ul">${item("113958", "future", "ثمانية 1", "الهلال", "الدرعية", "19:30")}
        ${item("113959", "future", "", "النصر", "القادسية", "21:00")}${item("113950", "now", "ثمانية 2", "الشباب", "الاتفاق", "16:40", "1", "0")}</div></div>
        <div class="3033 matchCard matchesList"><div class="title"><a class="tourTitle" href="/t"><h2>الدوري الإنجليزي</h2></a></div>
        <div class="ul">${item("113724", "future", "", "ليفربول", "سندرلاند", "21:30")}</div></div></section>"""

    private val day = "2026-12-03"
    private val before = ZonedDateTime.of(2026, 12, 3, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun list() = SiteMatches.matches(ChannelHints.parseYalla(page, day), before)
    private val panel = listOf(LiveChannel("1", "SA| THMANYAH 1 HD", ""), LiveChannel("2", "SA| THMANYAH 2 HD", ""), LiveChannel("3", "AR| beIN SPORTS 1 HD", ""))

    @Before fun noOtherRows() = ChannelHints.setRowsForTest(arrayOf())

    @Test fun theSitesOwnCards() {
        val rows = ChannelHints.parseYalla(page, day)
        val hilal = rows.first { it.id == "113958" }
        assertEquals("الدوري السعودي", hilal.competition)
        assertEquals("ثمانية 1", hilal.channel)
        assertEquals("19:30", hilal.time)
        assertEquals("future", hilal.state)
        assertEquals("https://mediayk.gemini.media/img/yallakora/iosteams/120/2025/10/22/hilal%20icon%20%281%29.webp", hilal.homeLogo)
        assertEquals("1", rows.first { it.id == "113950" }.homeScore)
    }

    @Test fun theMatchListArabicNamesCairoTimeNoYouthCups() {
        val l = list()
        assertEquals(listOf("yk:113950", "yk:113958", "yk:113959", "yk:113724"), l.map { it.key })
        val hilal = l.first { it.key == "yk:113958" }
        assertEquals("الهلال", hilal.home)
        assertEquals("الدرعية", hilal.away)
        // 19:30 in Cairo (UTC+2 in December) is 17:30 UTC
        assertEquals(ZonedDateTime.of(2026, 12, 3, 17, 30, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli(), hilal.kickoff)
        assertEquals("in", l.first { it.key == "yk:113950" }.state)
        assertEquals("1", l.first { it.key == "yk:113950" }.homeScore)
    }

    @Test fun aMatchOnIsReadAgainEveryTwoMinutes() {
        val rows = ChannelHints.parseYalla(page, day)
        assertTrue(ChannelHints.liveOn(rows, day, before)) // الشباب × الاتفاق is on
        val coming = rows.filter { it.state != "now" }
        assertTrue(!ChannelHints.liveOn(coming, day, before)) // nothing on, nothing due: every 30 minutes
        // 19:30 Cairo has passed and the page still says "coming": read again soon
        val after = ZonedDateTime.of(2026, 12, 3, 17, 40, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertTrue(ChannelHints.liveOn(coming, day, after))
        assertTrue(!ChannelHints.liveOn(coming, "2026-12-04", after))
    }

    @Test fun liveOnlyWhenTrulyOn() {
        val at = ZonedDateTime.of(2026, 12, 3, 14, 40, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        fun m(state: String, kickoff: Long) = Match("k", "c", "a", "b", "", "", kickoff, state, "1", "0")
        assertTrue(SiteMatches.liveNow(m("in", at), at + 30 * 60_000L))           // on, half an hour in
        assertTrue(!SiteMatches.liveNow(m("pre", at), at + 30 * 60_000L))         // the site says coming
        assertTrue(!SiteMatches.liveNow(m("in", at), at - 60 * 60_000L))          // marked on an hour before its time
        assertTrue(!SiteMatches.liveNow(m("in", at), at + 4 * 3600_000L))         // still marked on 4 hours after
        assertTrue(!SiteMatches.liveNow(m("post", at), at + 30 * 60_000L))        // over
    }

    @Test fun theChannelFromTheSameCard() {
        val o = LiveTv.options(list().first { it.key == "yk:113958" }, panel)
        assertEquals("site", o.source)
        assertEquals(listOf("1"), o.channels.map { it.id })
    }

    @Test fun notAnnouncedTheRightsHolder() {
        val nassr = LiveTv.options(list().first { it.key == "yk:113959" }, panel)
        assertEquals("rights" to listOf("1"), nassr.source to nassr.channels.map { it.id })
        assertTrue(nassr.rights)
        val epl = LiveTv.options(list().first { it.key == "yk:113724" }, panel)
        assertEquals("rights" to listOf("3"), epl.source to epl.channels.map { it.id })
        // the rights holder not in the subscription: no channel, and the reason names it
        val none = LiveTv.options(list().first { it.key == "yk:113959" }, panel.drop(2))
        assertEquals("none-rights" to listOf("ثمانية 1"), none.source to none.names)
        assertNull(SiteMatches.rightsChannel("كأس العالم للأندية"))
    }

    @Test fun italysCompetitionsAreOnStcTvSports() {
        for (c in listOf("الدوري الإيطالي", "كأس إيطاليا", "كأس السوبر الإيطالي", "Italian Serie A", "Coppa Italia"))
            assertEquals(c, listOf("STC TV SPORTS 1", "STARZPLAY SPORTS 1"), SiteMatches.rightsChannels(c))
        assertEquals("beIN SPORTS 1", SiteMatches.rightsChannel("الدوري الإسباني"))
        // the viewer's panel writes them "STC: STC TV SPORTS 1 ʰᵉᵛᶜ" and "STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ"
        val stc = LiveChannel("71", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "")
        val starz = LiveChannel("72", "STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ", "")
        assertEquals(listOf("71"), LiveTv.carrier(SiteMatches.rightsChannels("الدوري الإيطالي"), listOf(starz, stc)).map { it.id })
        assertEquals(listOf("72"), LiveTv.carrier(SiteMatches.rightsChannels("الدوري الإيطالي"), listOf(starz)).map { it.id })
    }

    /** Roma × Bologna, not announced, on the viewer's panel as its channels are written there (superscript "hevc"). */
    @Test fun anItalianMatchOpensOnTheViewersStcChannels() {
        val roma = Match("yk:1", "الدوري الإيطالي", "روما", "بولونيا", "", "", 0L, "pre", "", "")
        val names = listOf("### STC EXCLUSIVE ʰᵉᵛᶜ ###", "STC: STC TV SPORTS 2 ʰᵉᵛᶜ", "STC: STC TV THMANYAH ʰᵉᵛᶜ", "STC: THMANYAH.1 ʰᵉᵛᶜ",
            "STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ", "STC: STARZPLAY SPORTS 2 ʰᵉᵛᶜ", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ")
        val panel = names.mapIndexed { i, n -> LiveChannel("${i + 1}", n, "") }
        val o = LiveTv.options(roma, panel, emptyMap(), 0L)
        assertEquals("rights" to listOf("7"), o.source to o.channels.map { it.id })
        // without STC TV SPORTS 1: STARZPLAY SPORTS 1
        val o2 = LiveTv.options(roma, panel.filter { it.id != "7" }, emptyMap(), 0L)
        assertEquals("rights" to listOf("5"), o2.source to o2.channels.map { it.id })
        // the two networks under every spelling
        for (n in listOf("STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "STC TV SPORTS 1", "stc tv sports 1 HD", "STC SPORTS 1", "إس تي سي 1", "ꜱᴛᴄ ᴛᴠ ꜱᴘᴏʀᴛꜱ 1"))
            assertEquals(n, "stctv1", LiveTv.aliasKey(n))
        for (n in listOf("STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ", "STARZPLAY SPORTS 1", "Starz Play Sports 1", "ستارز بلاي 1", "ستارزبلاي سبورت 1"))
            assertEquals(n, "starzplay1", LiveTv.aliasKey(n))
        assertEquals("thmanyah1", LiveTv.aliasKey("STC: THMANYAH.1 ʰᵉᵛᶜ"))
    }

    /**
     * Fiorentina × Inter opened the section heading «##### STARZPLAY SPORT F #####»: headings are never channels, and
     * «SPO: STC 1 ᴿᴬᵂ» (the SPORT 4K section) is STC TV SPORTS 1, after STC EXCLUSIVE's copies, before the others.
     */
    @Test fun headingsAreNoChannelsAndStcsShortNamesAreItsChannels() {
        for (n in listOf("##### STARZPLAY SPORT F #####", "==== beIN ====", "---- SPORTS ----", "### STC EXCLUSIVE ʰᵉᵛᶜ ###"))
            assertTrue(n, LiveTv.separator(n))
        for (n in listOf("SPO: STC 1 ᴿᴬᵂ", "beIN SPORTS 1 HD", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "AR| ROTANA-CINEMA"))
            assertFalse(n, LiveTv.separator(n))
        for ((n, k) in listOf("SPO: STC 1 ᴿᴬᵂ" to "stctv1", "SPO: STC 2 ᴿᴬᵂ" to "stctv2", "SPO: STC 3 ᴿᴬᵂ" to "stctv3", "SPO: STC 4 ᴿᴬᵂ" to "stctv4",
                "SPO: STC SPORT 1 GOBX ᴿᴬᵂ" to "stctv1", "STC SPORT 2 GOBX" to "stctv2", "STC 1" to "stctv1"))
            assertEquals(n, k, LiveTv.aliasKey(n))
        val inter = Match("yk:9", "الدوري الإيطالي", "فيورنتينا", "إنتر ميلان", "", "", 0L, "pre", "", "")
        val sport4k = "SPORT 4K ▶ رياضة"
        val panel = listOf(
            LiveChannel("1", "##### STARZPLAY SPORT F #####", sport4k),
            LiveChannel("2", "SPO: STC 1 ᴿᴬᵂ", sport4k),
            LiveChannel("3", "SPO: STC 2 ᴿᴬᵂ", sport4k),
            LiveChannel("4", "##### SPORT 4K #####", sport4k),
        )
        val o = LiveTv.options(inter, panel, emptyMap(), 0L)
        assertEquals("rights" to listOf("2"), o.source to o.channels.map { it.id })
        // a heading is never picked, whatever name asks for it
        assertTrue(LiveTv.carrier(listOf("STARZPLAY"), panel).isEmpty())
        assertTrue(LiveTv.carrier(listOf("STARZPLAY SPORTS 1"), panel).isEmpty())
        // the order of copies: STC EXCLUSIVE's, then «SPO: STC 1», then the rest
        val more = panel + listOf(LiveChannel("5", "AR| STC TV SPORTS 1 HD", "Sports"), LiveChannel("6", "STC: STC TV SPORTS 1 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"))
        assertEquals(listOf("6", "2", "5"), LiveTv.options(inter, more, emptyMap(), 0L).channels.map { it.id })
    }

    /** The viewer's two STC sections, each with the same channels, "ᴴᴰ" and "ʰᵉᵛᶜ": read as sports, the HD copy first. */
    @Test fun stcSectionsAreSportsAndTheHdCopyComesFirst() {
        assertTrue(LiveMatch.sportCategory("STC EXCLUSIVE ᴴᴰ"))
        assertTrue(LiveMatch.sportCategory("STC EXCLUSIVE ʰᵉᵛᶜ"))
        val roma = Match("yk:2", "كأس إيطاليا", "روما", "بولونيا", "", "", 0L, "pre", "", "")
        val panel = listOf(
            LiveChannel("11", "STC: STC TV SPORTS 1 ʰᵉᵛᶜ", "hevc"), LiveChannel("12", "STC: STARZPLAY SPORTS 1 ʰᵉᵛᶜ", "hevc"),
            LiveChannel("13", "STC: THMANYAH 1 ʰᵉᵛᶜ", "hevc"), LiveChannel("21", "STC: STC TV SPORTS 1 ᴴᴰ", "hd"),
            LiveChannel("22", "STC: STARZPLAY SPORTS 1 ᴴᴰ", "hd"), LiveChannel("23", "STC: THMANYAH 1 ᴴᴰ", "hd"),
            LiveChannel("24", "STC: STARZPLAY SPORTS 2 ᴴᴰ", "hd"))
        val o = LiveTv.options(roma, panel, emptyMap(), 0L)
        assertEquals("rights" to listOf("21", "11"), o.source to o.channels.map { it.id })
        assertEquals("HD", LiveTv.qualityLabel("STC: STC TV SPORTS 1 ᴴᴰ").substringBefore(" "))
        assertEquals("STC TV SPORTS 1", LiveMatch.shown("STC: STC TV SPORTS 1 ᴴᴰ"))
        val o2 = LiveTv.options(roma, panel.filter { "STC TV" !in it.name }, emptyMap(), 0L)
        assertEquals(listOf("22", "12"), o2.channels.map { it.id })
    }
}
