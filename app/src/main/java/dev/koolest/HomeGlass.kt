package dev.koolest

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View

/**
 * The home's background picture, blurred once, for the glass panes: each pane draws the part of the blurred picture
 * that lies behind it, so the picture shows through it softened (as frosted glass), whatever the Android version.
 */
internal object HomeBackdrop {
    @Volatile var blurred: Bitmap? = null
    private var srcW = 1
    private var srcH = 1
    var home: View? = null // the home's root: the picture fills it, centre-cropped

    fun load(res: Resources, id: Int) {
        if (blurred != null) return
        val src = BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false }) ?: return
        srcW = src.width; srcH = src.height
        blurred = frost(src)
        src.recycle()
    }

    /** Maps the blurred picture onto the home's coordinates, as the background ImageView shows it (centre crop). */
    fun matrix(m: Matrix): Boolean {
        val b = blurred ?: return false
        val h = home ?: return false
        if (h.width <= 0 || h.height <= 0) return false
        val s = maxOf(h.width / srcW.toFloat(), h.height / srcH.toFloat())
        m.reset()
        m.postScale(s * srcW / b.width, s * srcH / b.height)
        m.postTranslate((h.width - srcW * s) / 2f, (h.height - srcH * s) / 2f)
        return true
    }
}

/**
 * A pane of the design's glass: the blurred background behind it, a light tint that keeps text readable, a soft sheen
 * at the top, a faint golden glow inside the edge and a shining golden rim.
 */
internal class HomeGlass(private val radius: Float, private val density: Float, private val dark: Int = 0x8C0A1430.toInt()) : Drawable() {
    private val clip = Path()
    private val r = RectF()
    private val m = Matrix()
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onBoundsChange(b: android.graphics.Rect) {
        r.set(b)
        clip.reset(); clip.addRoundRect(r, radius, radius, Path.Direction.CW)
        tint.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0x40243C70, dark), null, Shader.TileMode.CLAMP)
        sheen.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.45f, 0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        rim.strokeWidth = 1.3f * density
        rim.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xFFF6DC9A.toInt(), 0xCCB8862E.toInt(), 0xFFF6DC9A.toInt(), 0xCCB8862E.toInt()), null, Shader.TileMode.CLAMP)
        glow.strokeWidth = 6f * density
        glow.color = 0x22E8C26A
    }

    /** Where the pane sits in the home: its view's offset from the home's root (scrolling and moving included). */
    private fun offset(): Pair<Float, Float>? {
        var v = callback as? View ?: return null
        val home = HomeBackdrop.home ?: return null
        var x = 0f
        var y = 0f
        while (v !== home) {
            x += v.left + v.translationX - (if (v !== callback) v.scrollX else 0)
            y += v.top + v.translationY - (if (v !== callback) v.scrollY else 0)
            v = v.parent as? View ?: return null
        }
        return x to y
    }

    override fun draw(c: Canvas) {
        c.save()
        c.clipPath(clip)
        val b = HomeBackdrop.blurred
        val at = offset()
        if (b != null && at != null && HomeBackdrop.matrix(m)) {
            m.postTranslate(-at.first, -at.second)
            c.drawBitmap(b, m, pic)
        }
        c.drawRect(r, tint)
        c.drawRect(r, sheen)
        val inset = glow.strokeWidth / 2
        c.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, radius, radius, glow)
        c.restore()
        val e = rim.strokeWidth / 2
        c.drawRoundRect(r.left + e, r.top + e, r.right - e, r.bottom - e, radius, radius, rim)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
