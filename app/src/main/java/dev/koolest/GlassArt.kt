package dev.koolest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.min

/**
 * The glass cards of OUSWIS Glass TV's own rows, drawn once into a bitmap the size of a home card, so they scroll,
 * focus and light up exactly like every other card (and cost nothing per frame): deep night blue under violet and
 * blue light, a sheen across the top and a hairline edge, as frosted glass in a dark room.
 */
internal sealed class ArtSpec {
    class Prayer(val name: String, val time: String, val next: Boolean, val note: String) : ArtSpec()
    class Game(val competition: String, val home: String, val away: String, val homeLogo: String, val awayLogo: String,
               val centre: String, val under: String, val live: Boolean) : ArtSpec()
    class Poster(val title: String, val meta: String, val image: String) : ArtSpec()
}

internal object GlassArt {
    const val VIOLET = 0xFF8B5CF6.toInt()
    const val BLUE = 0xFF3B82F6.toInt()
    private const val NIGHT = 0xFF0B0F2A.toInt()
    private const val INDIGO = 0xFF1B1150.toInt()

    private var bold: Typeface? = null
    private var regular: Typeface? = null

    private fun fonts(c: Context) {
        if (bold != null) return
        bold = try { c.resources.getFont(R.font.vazirmatn_bold) } catch (e: Exception) { Typeface.DEFAULT_BOLD }
        regular = try { c.resources.getFont(R.font.vazirmatn_medium) } catch (e: Exception) { Typeface.DEFAULT }
    }

    /** Draws [spec] at [w] × [h] px; [picture] fetches a logo or poster (null if it can't be had). */
    fun render(c: Context, spec: ArtSpec, w: Int, h: Int, rtl: Boolean, picture: (String) -> Bitmap?): Bitmap {
        fonts(c)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        when (spec) {
            is ArtSpec.Prayer -> prayer(cv, spec, w, h)
            is ArtSpec.Game -> game(cv, spec, w, h, picture)
            is ArtSpec.Poster -> poster(cv, spec, w, h, rtl, picture)
        }
        return bmp
    }

    /** The glass ground every card shares; [glow] brightens it (the next prayer, a live match). */
    private fun ground(cv: Canvas, w: Int, h: Int, glow: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), INDIGO, NIGHT, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = RadialGradient(w * .18f, h * .1f, w * .7f, withAlpha(VIOLET, if (glow) 150 else 95), 0, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = RadialGradient(w * .9f, h * 1f, w * .6f, withAlpha(BLUE, if (glow) 120 else 70), 0, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        sheen(cv, w, h)
    }

    private fun sheen(cv: Canvas, w: Int, h: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h * .55f, 0x22FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h * .55f, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = maxOf(1f, h / 160f)
        p.color = 0x30FFFFFF
        val inset = p.strokeWidth / 2
        cv.drawRect(inset, inset, w - inset, h - inset, p)
    }

    private fun text(size: Float, color: Int, face: Typeface?, align: Paint.Align = Paint.Align.CENTER) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = face
        textAlign = align
    }

    /** One line, cut with an ellipsis to [max] px. */
    private fun fit(s: String, p: TextPaint, max: Float) = TextUtils.ellipsize(s, p, max, TextUtils.TruncateAt.END).toString()

    private fun prayer(cv: Canvas, s: ArtSpec.Prayer, w: Int, h: Int) {
        ground(cv, w, h, s.next)
        val name = text(h * .17f, Color.WHITE, bold)
        cv.drawText(fit(s.name, name, w * .9f), w / 2f, h * .36f, name)
        val time = text(h * .25f, if (s.next) Color.WHITE else 0xE6FFFFFF.toInt(), bold)
        cv.drawText(s.time, w / 2f, h * .68f, time)
        if (s.note.isNotEmpty()) {
            val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (s.next) VIOLET else 0x33FFFFFF }
            val note = text(h * .1f, Color.WHITE, regular)
            val tw = min(note.measureText(s.note) + h * .16f, w * .9f)
            val r = RectF(w / 2f - tw / 2, h * .76f, w / 2f + tw / 2, h * .92f)
            cv.drawRoundRect(r, r.height() / 2, r.height() / 2, pill)
            cv.drawText(fit(s.note, note, tw - h * .1f), w / 2f, r.centerY() + note.textSize * .36f, note)
        }
    }

    private fun game(cv: Canvas, s: ArtSpec.Game, w: Int, h: Int, picture: (String) -> Bitmap?) {
        // No ground: the card's own glass (MainActivity.matchGlass) shows through, and the home's waves behind it.
        val comp = text(h * .095f, 0xCCFFFFFF.toInt(), regular)
        cv.drawText(fit(s.competition, comp, w * .9f), w / 2f, h * .16f, comp)
        val logo = h * .36f
        val cy = h * .46f
        // Home on the right as Arabic reads it is a matter of the names below; logos keep the feed's home-left order
        // so the score in the centre reads the usual way.
        listOf(w * .2f to s.homeLogo, w * .8f to s.awayLogo).forEach { (cx, url) ->
            val dst = RectF(cx - logo / 2, cy - logo / 2, cx + logo / 2, cy + logo / 2)
            val b = url.takeIf { it.isNotEmpty() }?.let(picture)
            if (b != null) {
                val scale = min(dst.width() / b.width, dst.height() / b.height)
                val bw = b.width * scale
                val bh = b.height * scale
                cv.drawBitmap(b, null, RectF(dst.centerX() - bw / 2, dst.centerY() - bh / 2, dst.centerX() + bw / 2, dst.centerY() + bh / 2),
                    Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            } else {
                cv.drawCircle(dst.centerX(), dst.centerY(), logo / 2.4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF })
            }
        }
        val names = text(h * .11f, Color.WHITE, bold)
        cv.drawText(fit(s.home, names, w * .36f), w * .2f, h * .8f, names)
        cv.drawText(fit(s.away, names, w * .36f), w * .8f, h * .8f, names)
        val centre = text(if (s.live) h * .19f else h * .15f, Color.WHITE, bold)
        cv.drawText(s.centre, w / 2f, cy + centre.textSize * .35f, centre)
        if (s.under.isNotEmpty()) {
            // the day and the channel's short name, whole: smaller when long rather than cut (between the two logos)
            val under = text(h * .085f, if (s.live) 0xFFFF5A6E.toInt() else 0xCCFFFFFF.toInt(), regular)
            val room = w * .4f
            under.measureText(s.under).let { tw -> if (tw > room) under.textSize = maxOf(h * .055f, under.textSize * room / tw) }
            cv.drawText(fit(s.under, under, room), w / 2f, cy + h * .2f, under)
        }
    }

    private fun poster(cv: Canvas, s: ArtSpec.Poster, w: Int, h: Int, rtl: Boolean, picture: (String) -> Bitmap?) {
        val art = s.image.takeIf { it.isNotEmpty() }?.let(picture)
        if (art == null) {
            ground(cv, w, h, false)
        } else {
            // The poster, frosted, fills the card; the sharp poster stands on the start side.
            val soft = frost(art)
            val src = centreCrop(soft.width, soft.height, w, h)
            cv.drawBitmap(soft, src, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            val shade = Paint().apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), 0f, if (rtl) 0x99000000.toInt() else 0x33000000, if (rtl) 0x33000000 else 0x99000000.toInt(), Shader.TileMode.CLAMP)
            }
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), shade)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { color = withAlpha(INDIGO, 70) })
        }
        val pad = h * .08f
        val ph = h - 2 * pad
        val pw = if (art != null) min(ph * art.width / art.height, w * .42f) else 0f
        if (art != null) {
            val x = if (rtl) w - pad - pw else pad
            val dst = RectF(x, pad, x + pw, pad + ph)
            cv.save()
            val clip = android.graphics.Path().apply { addRoundRect(dst, h * .04f, h * .04f, android.graphics.Path.Direction.CW) }
            cv.clipPath(clip)
            cv.drawBitmap(art, centreCrop(art.width, art.height, pw.toInt().coerceAtLeast(1), ph.toInt().coerceAtLeast(1)), dst,
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            cv.restore()
        }
        // Title (two lines at most) and the year and rating beside the poster.
        val textW = (w - pw - pad * 3).toInt().coerceAtLeast(10)
        val tx = if (rtl) pad else (if (art != null) pad * 2 + pw else pad)
        val title = text(h * .12f, Color.WHITE, bold, Paint.Align.LEFT)
        val layout = StaticLayout.Builder.obtain(s.title, 0, s.title.length, title, textW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(3)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val metaPaint = text(h * .09f, 0xCCFFFFFF.toInt(), regular, Paint.Align.LEFT)
        val blockH = layout.height + if (s.meta.isNotEmpty()) metaPaint.textSize * 1.6f else 0f
        cv.save()
        cv.translate(tx, (h - blockH) / 2)
        layout.draw(cv)
        cv.restore()
        if (s.meta.isNotEmpty()) {
            val meta = fit(s.meta, metaPaint, textW.toFloat())
            val mx = if (rtl) tx + textW - metaPaint.measureText(meta) else tx
            cv.drawText(meta, mx, (h - blockH) / 2 + layout.height + metaPaint.textSize * 1.3f, metaPaint)
        }
        sheen(cv, w, h)
    }

    /** The part of a [sw] × [sh] picture that fills a [w] × [h] frame, centred. */
    private fun centreCrop(sw: Int, sh: Int, w: Int, h: Int): Rect {
        val scale = maxOf(w.toFloat() / sw, h.toFloat() / sh)
        val cw = (w / scale).toInt().coerceIn(1, sw)
        val ch = (h / scale).toInt().coerceIn(1, sh)
        return Rect((sw - cw) / 2, (sh - ch) / 2, (sw - cw) / 2 + cw, (sh - ch) / 2 + ch)
    }

    private fun withAlpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a shl 24)
}
