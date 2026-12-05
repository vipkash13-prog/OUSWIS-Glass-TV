package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoField

class PrayerTimesTest {
    private fun hm(s: String) = s.split(':').let { it[0].toInt() * 60 + it[1].toInt() }

    /** Riyadh, 2 December 2026, UTC+3: the PrayTimes method's own results (Umm al-Qura angles), to the minute. */
    @Test fun riyadhWinter() {
        val t = PrayerTimes.compute(LocalDate.of(2026, 12, 2), 24.7136, 46.6753, 3.0, ramadan = false)
        val want = listOf("04:58", "06:21", "11:43", "14:44", "17:04", "18:34").map(::hm)
        for (i in want.indices) assertTrue("time $i: ${t[i]} vs ${want[i]}", Math.abs(t[i] - want[i]) <= 1)
    }

    @Test fun riyadhSummer() {
        val t = PrayerTimes.compute(LocalDate.of(2026, 6, 21), 24.7136, 46.6753, 3.0, ramadan = false)
        val want = listOf("03:33", "05:05", "11:55", "15:16", "18:45", "20:15").map(::hm)
        for (i in want.indices) assertTrue("time $i: ${t[i]} vs ${want[i]}", Math.abs(t[i] - want[i]) <= 1)
    }

    @Test fun inOrderAndIshaInterval() {
        val t = PrayerTimes.compute(LocalDate.of(2026, 3, 21), 21.4225, 39.8262, 3.0, ramadan = false)
        for (i in 1 until PrayerTimes.COUNT) assertTrue(t[i] > t[i - 1])
        assertEquals(90, t[5] - t[4])
        val r = PrayerTimes.compute(LocalDate.of(2026, 3, 21), 21.4225, 39.8262, 3.0, ramadan = true)
        assertEquals(120, r[5] - r[4])
    }

    @Test fun nextSkipsSunrise() {
        val t = intArrayOf(300, 380, 700, 880, 1020, 1110)
        assertEquals(0, PrayerTimes.next(t, 200))
        assertEquals(2, PrayerTimes.next(t, 320)) // after Fajr, before sunrise: Dhuhr is the next prayer
        assertEquals(-1, PrayerTimes.next(t, 1200))
    }

    @Test fun hijriIsUmmAlQura() {
        val h = hijri(LocalDate.of(2026, 12, 2))
        assertEquals(1448, h.get(ChronoField.YEAR))
        assertEquals(6, h.get(ChronoField.MONTH_OF_YEAR)) // Jumada al-Akhirah
    }
}
