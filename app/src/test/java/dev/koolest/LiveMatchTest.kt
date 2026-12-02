package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMatchTest {
    private val kick = 1_000_000_000_000L
    private fun p(title: String, start: Long = kick - 15 * 60_000L, end: Long = kick + 2 * 3600_000L) = Programme(title, start, end)

    @Test fun guideNamesBothTeams() {
        assertTrue(LiveMatch.carries(p("Al Hilal vs Al Nassr"), kick, kick - 3600_000L, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
        assertTrue(LiveMatch.carries(p("الدوري: الهلال × النصر مباشر"), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
        assertTrue(LiveMatch.carries(p("Live: Al-Hilal - Al-Nassr"), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
    }

    @Test fun notThisMatch() {
        assertFalse(LiveMatch.carries(p("Al Hilal vs Al Ahli"), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
        assertFalse(LiveMatch.carries(p("Al Hilal vs Al Nassr (R)"), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر")) // a rerun
        assertFalse(LiveMatch.carries(p("Al Hilal vs Al Nassr highlights"), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
        // the programme is another day
        assertFalse(LiveMatch.carries(p("Al Hilal vs Al Nassr", kick + 86_400_000L, kick + 90_000_000L), kick, kick, "Al Hilal", "الهلال", "Al Nassr", "النصر"))
        assertFalse(LiveMatch.carries(p("Manchester City vs Liverpool"), kick, kick, "Manchester United", "مانشستر يونايتد", "Liverpool", "ليفربول"))
    }

    @Test fun oneEntryPerChannelBestCopyFirst() {
        val all = listOf(
            LiveChannel("1", "FR| beIN SPORTS 1 4K", "s"), LiveChannel("2", "AR| beIN SPORTS 1 HD", "s"),
            LiveChannel("3", "beIN SPORTS 2", "s"), LiveChannel("4", "SSC 1 HD", "s"),
        )
        val out = LiveMatch.dedupe(listOf(all[0], all[2]), all)
        assertEquals(listOf("2", "3"), out.map { it.id })
        assertEquals("beIN SPORTS 1", LiveMatch.shown("AR| beIN SPORTS 1 HD"))
    }

    @Test fun feedBroadcaster() {
        val all = listOf(LiveChannel("1", "beIN SPORTS 1 HD", "s"), LiveChannel("2", "SSC 1", "s"), LiveChannel("3", "MBC Action", "s"))
        assertEquals(listOf("1"), LiveMatch.byBroadcast(listOf("beIN SPORTS"), all).map { it.id })
        assertEquals(emptyList<String>(), LiveMatch.byBroadcast(listOf("TV"), all).map { it.id })
    }

    @Test fun adultNeverASport() {
        assertTrue(LiveMatch.ADULT.containsMatchIn("XXX Adult"))
        assertTrue(LiveMatch.ADULT.containsMatchIn("+18 Hot"))
        assertFalse(LiveMatch.ADULT.containsMatchIn("beIN SPORTS 1"))
    }

    @Test fun guideTitles() {
        assertEquals("Al Hilal vs Al Nassr", LiveMatch.decode(java.util.Base64.getEncoder().encodeToString("Al Hilal vs Al Nassr".toByteArray())))
        assertEquals("الهلال × النصر", LiveMatch.decode(java.util.Base64.getEncoder().encodeToString("الهلال × النصر".toByteArray())))
        assertEquals("Plain title", LiveMatch.decode("Plain title"))
    }
}
