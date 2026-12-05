package dev.koolest

import org.junit.Assert.assertEquals
import org.junit.Test

/** The channel's short Arabic name on the match cards (the viewer's own channel names). */
class ShortChannelTest {
    @Test fun shortArabicNames() {
        assertEquals("شاهد سبورت ١", LiveTv.shortArabic("F: SHAHID SPORT 1"))
        assertEquals("بي إن سبورت ١", LiveTv.shortArabic("beIN SPORTS 1"))
        assertEquals("بي إن سبورت ماكس ٢", LiveTv.shortArabic("beIN SPORTS MAX 2"))
        assertEquals("إس تي سي ١", LiveTv.shortArabic("STC TV SPORTS 1"))
        assertEquals("إس تي سي ١", LiveTv.shortArabic("STC: STC TV SPORTS 1 ᴴᴰ"))
        assertEquals("ثمانية ١", LiveTv.shortArabic("SA| THMANYAH 1 HD"))
        assertEquals("ثمانية ١", LiveTv.shortArabic("ثمانية 1"))
        assertEquals("Some Channel", LiveTv.shortArabic("Some Channel"))
        assertEquals("", LiveTv.shortArabic(""))
    }
}
