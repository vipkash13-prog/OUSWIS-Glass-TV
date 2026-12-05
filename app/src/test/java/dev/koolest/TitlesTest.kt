package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TitlesTest {
    @Test fun persianTitlesAreTold() {
        assertTrue(Titles.isPersian("حلزون سفید"))
        assertTrue(Titles.isPersian("سقوط نهنگ Whalefall (2025)"))
        assertTrue(Titles.isPersian("FA| Snail"))
        assertFalse(Titles.isPersian("الحلزون الأبيض"))
        assertFalse(Titles.isPersian("فيلم عربي"))
        assertFalse(Titles.isPersian("Jack and Lou (2025)"))
    }

    @Test fun tagsGo() {
        assertEquals("The Good Boss", Titles.clean("AR-SUBS - The Good Boss (2026) (IT)"))
        assertEquals("Joyeux Noël, Mr. Plankton", Titles.clean("FR - Joyeux Noël, Mr. Plankton"))
        assertEquals("On the Hunt", Titles.clean("NF - On the Hunt"))
        assertEquals("Jack and Lou", Titles.clean("S - Jack and Lou"))
        assertEquals("X-Men", Titles.clean("X-Men"))
        assertEquals("جک و لو: یک داستان", Titles.arabicName("جک و لو: یک داستان Jack And Lou: A Gangster Love Story ( 2025 )"))
        assertEquals("Jack And Lou", Titles.arabicName("Jack And Lou"))
        assertEquals("فيلم عربي", Titles.arabicName("فيلم عربي"))
        assertEquals(Titles.workKey("Jack and Lou (2025)"), Titles.workKey("JACK AND LOU"))
        assertEquals("Dune: Part Two", Titles.clean("|EN| Dune: Part Two"))
        assertEquals("Wednesday", Titles.clean("4K - Wednesday"))
    }

    @Test fun wordsStay() {
        assertEquals("NCIS - Origins", Titles.clean("NCIS - Origins"))
        assertEquals("الهيبة - العودة", Titles.clean("الهيبة - العودة"))
        assertEquals("AR", Titles.clean("AR")) // nothing left: keep it as it was
    }

    @Test fun arabicFirst() {
        assertEquals(2, Titles.arabicRank("الاختيار 3", false))
        assertEquals(2, Titles.arabicRank("AR - Al Hayba", false))
        assertEquals(1, Titles.arabicRank("AR-SUBS - The Good Boss", false))
        assertEquals(2, Titles.arabicRank("Some film", true))
        assertEquals(0, Titles.arabicRank("FR - Mickey, Noël", false))
    }
}
