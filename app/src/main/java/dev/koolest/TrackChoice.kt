package dev.koolest

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

/**
 * The sound and subtitle tracks of a film or an episode (after OUSWIS TV's TrackChoice): what the file has, named by
 * language, which one plays, and the viewer's choice, kept for every later film and episode when the file has that
 * language. With no choice made: Arabic sound when the file has it; otherwise the original sound with Arabic subtitles.
 */
internal object TrackChoice {
    const val OFF = "off"

    class Option(val type: Int, val group: Tracks.Group, val index: Int, val lang: String, val label: String, val selected: Boolean)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("ouswis-tracks", Context.MODE_PRIVATE)
    fun savedAudio(c: Context) = prefs(c).getString("audio", "").orEmpty()
    fun savedText(c: Context) = prefs(c).getString("text", "").orEmpty()

    private val ISO3 = mapOf("ara" to "ar", "eng" to "en", "fre" to "fr", "fra" to "fr", "ger" to "de", "deu" to "de", "spa" to "es",
        "tur" to "tr", "hin" to "hi", "urd" to "ur", "per" to "fa", "fas" to "fa", "ita" to "it", "rus" to "ru", "jpn" to "ja",
        "kor" to "ko", "chi" to "zh", "zho" to "zh", "por" to "pt", "dut" to "nl", "nld" to "nl", "ind" to "id", "may" to "ms", "msa" to "ms")
    private val NAMES = mapOf("ar" to "عربي", "en" to "إنجليزي", "fr" to "فرنسي", "de" to "ألماني", "es" to "إسباني", "tr" to "تركي",
        "hi" to "هندي", "ur" to "أردو", "fa" to "فارسي", "it" to "إيطالي", "ru" to "روسي", "ja" to "ياباني", "ko" to "كوري",
        "zh" to "صيني", "pt" to "برتغالي", "nl" to "هولندي", "id" to "إندونيسي", "ms" to "ملايو")

    /** "ara", "ar-SA", "Arabic" or a label naming it: "ar". Empty when it isn't known. */
    fun lang(f: Format): String {
        var l = f.language?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val cut = l.indexOfFirst { it == '-' || it == '_' }
        if (cut > 0) l = l.substring(0, cut)
        l = ISO3[l] ?: l
        if (l == "und" || l == "unknown" || l == "mul") l = ""
        val label = f.label?.lowercase(Locale.ROOT).orEmpty()
        if (l.isEmpty() || l.length > 3) {
            if (l.startsWith("arab") || "arab" in label || "عرب" in label) return "ar"
            if (l.startsWith("engl") || "english" in label) return "en"
            if (l.length > 3) l = ""
        }
        return l
    }

    fun name(lang: String): String {
        if (lang.isEmpty()) return ""
        NAMES[lang]?.let { return it }
        return try { Locale(lang).getDisplayLanguage(Locale("ar")).takeIf { it.isNotEmpty() && !it.equals(lang, true) } ?: lang } catch (e: Exception) { lang }
    }

    /** The playable tracks of one kind (C.TRACK_TYPE_AUDIO or C.TRACK_TYPE_TEXT), named for the menu. */
    fun options(tracks: Tracks?, type: Int): List<Option> {
        val out = ArrayList<Option>()
        if (tracks == null) return out
        var n = 0
        for (g in tracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                if (type == C.TRACK_TYPE_TEXT && f.sampleMimeType?.contains("cea") == true) continue // broadcast captions
                n++
                val l = lang(f)
                val label = name(l).ifEmpty { (if (type == C.TRACK_TYPE_AUDIO) "صوت " else "ترجمة ") + n }
                out += Option(type, g, i, l, label, g.isTrackSelected(i))
            }
        }
        // The same language twice: tell them apart (its own title, or 5.1).
        val twice = out.groupingBy { it.label }.eachCount()
        return out.mapIndexed { k, o ->
            if ((twice[o.label] ?: 0) < 2) o else {
                val f = o.group.getTrackFormat(o.index)
                val extra = f.label?.trim()?.takeIf { it.isNotEmpty() } ?: if (f.channelCount > 2) (if (f.channelCount == 6) "5.1" else "${f.channelCount} قنوات") else "مسار ${k + 1}"
                Option(o.type, o.group, o.index, o.lang, o.label + " · " + extra, o.selected)
            }
        }
    }

    /** The viewer picked this one (text: null is "no subtitles"); kept for the next films and episodes. */
    fun pick(c: Context, p: ExoPlayer, type: Int, o: Option?) {
        val b = p.trackSelectionParameters.buildUpon()
        if (o == null) b.clearOverridesOfType(type).setTrackTypeDisabled(type, true)
        else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(o.group.mediaTrackGroup, o.index))
        p.trackSelectionParameters = b.build()
        val key = if (type == C.TRACK_TYPE_AUDIO) "audio" else "text"
        if (o == null) prefs(c).edit().putString(key, OFF).apply()
        else if (o.lang.isNotEmpty()) prefs(c).edit().putString(key, o.lang).apply()
    }

    /** Once per file, when its tracks are known: the saved choice where the file has it, else the defaults. Returns what it did. */
    fun applyDefaults(c: Context, p: ExoPlayer, tracks: Tracks): String {
        val audio = options(tracks, C.TRACK_TYPE_AUDIO)
        val text = options(tracks, C.TRACK_TYPE_TEXT)
        val b = p.trackSelectionParameters.buildUpon()
        var audioLang = audio.firstOrNull { it.selected }?.lang.orEmpty()
        val want = savedAudio(c).takeIf { it.isNotEmpty() && it != OFF }?.let { s -> audio.firstOrNull { it.lang == s } } ?: audio.firstOrNull { it.lang == "ar" }
        if (want != null && audio.size > 1) {
            b.setOverrideForType(TrackSelectionOverride(want.group.mediaTrackGroup, want.index))
            audioLang = want.lang
        }
        val st = savedText(c)
        val sub = if (st == OFF) null else (st.takeIf { it.isNotEmpty() }?.let { s -> text.firstOrNull { it.lang == s } }
            ?: if (audioLang != "ar") text.firstOrNull { it.lang == "ar" } else null)
        if (sub == null) b.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(sub.group.mediaTrackGroup, sub.index))
        p.trackSelectionParameters = b.build()
        return "audio=${audioLang.ifEmpty { "default" }} (${audio.size}) text=${sub?.lang ?: "off"} (${text.size})"
    }
}
