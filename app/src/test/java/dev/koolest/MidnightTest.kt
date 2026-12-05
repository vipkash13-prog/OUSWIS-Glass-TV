package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Test

/** Barcelona's match began before midnight: the new day's list must not drop it while it's being played. */
class MidnightTest {
    private val midnight = 1_800_000_000_000L
    private fun m(key: String, home: String, at: Long, state: String) = Match(key, "الدوري الإسباني", home, "ب", "", "", at, state, "", "")

    @Test fun aMatchStillOnStaysAfterMidnight() {
        val barca = m("yk:1", "برشلونة", midnight - 60 * 60_000L, "in")      // began at 23:00
        val over = m("yk:2", "ريال", midnight - 3 * 3600_000L, "post")         // over
        val longAgo = m("yk:3", "إشبيلية", midnight - 4 * 3600_000L, "in")    // its time long past (the site's state stale)
        val today = m("yk:9", "فالنسيا", midnight + 18 * 3600_000L, "pre")
        val now = midnight + 10 * 60_000L                                       // 00:10
        assertEquals(listOf("yk:1", "yk:9"), SiteMatches.keepRunning(listOf(barca, over, longAgo), listOf(today), now).map { it.key })
        // once its time is up (2½ hours from kickoff), it goes
        assertEquals(listOf("yk:9"), SiteMatches.keepRunning(listOf(barca), listOf(today), midnight + 100 * 60_000L).map { it.key })
        // the new day's page has it too: once only
        assertEquals(listOf("yk:1"), SiteMatches.keepRunning(listOf(barca), listOf(barca), now).map { it.key })
    }
}
