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
    // The picture's gentle movement (HomeMotion): its scale about the centre and its shift, so the panes show what is
    // really behind them while it drifts.
    private var scale = 1f
    private var dx = 0f
    private var dy = 0f
    private val panes = java.util.Collections.newSetFromMap(java.util.WeakHashMap<HomeGlass, Boolean>())

    fun register(g: HomeGlass) { panes += g }

    /** The picture moved: every pane draws its part again (a few small redraws, ten times a second at most). */
    fun shift(s: Float, x: Float, y: Float) {
        if (s == scale && Math.abs(x - dx) < 0.25f && Math.abs(y - dy) < 0.25f) return
        scale = s; dx = x; dy = y
        for (p in panes.toList()) p.invalidateSelf()
    }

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
        if (scale != 1f) m.postScale(scale, scale, h.width / 2f, h.height / 2f)
        m.postTranslate(dx, dy)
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
    private val foot = Paint(Paint.ANTI_ALIAS_FLAG)   // the design's light along the bottom edge's middle
    private val footGlow = Paint(Paint.ANTI_ALIAS_FLAG)

    init { HomeBackdrop.register(this) }

    override fun onBoundsChange(b: android.graphics.Rect) {
        r.set(b)
        clip.reset(); clip.addRoundRect(r, radius, radius, Path.Direction.CW)
        tint.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(0x40243C70, dark), null, Shader.TileMode.CLAMP)
        sheen.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * 0.45f, 0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        rim.strokeWidth = 1.3f * density
        rim.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(0xFFF6DC9A.toInt(), 0xCCB8862E.toInt(), 0xFFF6DC9A.toInt(), 0xCCB8862E.toInt()), null, Shader.TileMode.CLAMP)
        glow.strokeWidth = 6f * density
        glow.color = 0x22E8C26A
        foot.shader = LinearGradient(r.left, 0f, r.right, 0f, intArrayOf(0x00F6DC9A, 0xFFFFE9B0.toInt(), 0x00F6DC9A), floatArrayOf(0.15f, 0.5f, 0.85f), Shader.TileMode.CLAMP)
        footGlow.shader = android.graphics.RadialGradient(r.centerX(), r.bottom, r.width() * 0.32f, 0x50E8C26A, 0x00E8C26A, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(1f, 0.22f, r.centerX(), r.bottom) })
        }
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
        c.drawRect(r, footGlow)
        c.restore()
        val e = rim.strokeWidth / 2
        c.drawRoundRect(r.left + e, r.top + e, r.right - e, r.bottom - e, radius, radius, rim)
        c.drawRect(r.left, r.bottom - 2.2f * density, r.right, r.bottom - 0.4f * density, foot)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * The home's gentle movements, all optional (Settings → Look → Motion): the background picture drifts very slowly,
 * and moves a little against the focus as the remote walks the screen, for a sense of depth. Only the picture moves
 * (and the panes redraw what is behind them), ten steps a second while drifting: the remote's keys never wait for it.
 */
internal class HomeMotion(private val bg: android.widget.ImageView, private val density: Float, private val paused: () -> Boolean) {
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val t0 = android.os.SystemClock.uptimeMillis()
    private var on = false
    private var px = 0f
    private var py = 0f
    private var anim: android.animation.ValueAnimator? = null
    private val m = Matrix()

    private val drift = object : Runnable {
        override fun run() {
            if (!paused()) apply()
            ui.postDelayed(this, 100)
        }
    }

    fun setOn(v: Boolean) {
        on = v
        ui.removeCallbacks(drift)
        anim?.cancel()
        if (v) {
            ui.post(drift)
        } else {
            px = 0f; py = 0f
            bg.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            HomeBackdrop.shift(1f, 0f, 0f)
        }
    }

    fun pause() { ui.removeCallbacks(drift); anim?.cancel() }
    fun resume() { if (on) { ui.removeCallbacks(drift); ui.post(drift) } }

    /** The focus moved to (x, y) of a w × h screen: the picture glides a little the other way. */
    fun focusAt(x: Float, y: Float, w: Int, h: Int) {
        if (!on || w <= 0 || h <= 0) return
        val tx = -(x / w - 0.5f) * 2 * PARALLAX_X * density
        val ty = -(y / h - 0.5f) * 2 * PARALLAX_Y * density
        val fx = px; val fy = py
        anim?.cancel()
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { a -> val f = a.animatedValue as Float; px = fx + (tx - fx) * f; py = fy + (ty - fy) * f; apply() }
            start()
        }
    }

    /**
     * Moves the picture inside its view (its image matrix: a redraw only; moving the view itself would tell the
     * accessibility service the screen changed, ten times a second).
     */
    private fun apply() {
        val d = bg.drawable ?: return
        val vw = bg.width.toFloat(); val vh = bg.height.toFloat()
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        if (vw <= 0 || vh <= 0 || dw <= 0 || dh <= 0) return
        val t = (android.os.SystemClock.uptimeMillis() - t0) / 1000.0
        val x = (Math.sin(2 * Math.PI * t / 47) * DRIFT_X * density).toFloat() + px
        val y = (Math.sin(2 * Math.PI * t / 31) * DRIFT_Y * density).toFloat() + py
        val s0 = maxOf(vw / dw, vh / dh) // centre crop, as before, then a little larger and shifted
        m.setScale(s0, s0)
        m.postTranslate((vw - dw * s0) / 2f, (vh - dh * s0) / 2f)
        m.postScale(SCALE, SCALE, vw / 2f, vh / 2f)
        m.postTranslate(x, y)
        if (bg.scaleType != android.widget.ImageView.ScaleType.MATRIX) bg.scaleType = android.widget.ImageView.ScaleType.MATRIX
        bg.imageMatrix = m
        HomeBackdrop.shift(SCALE, x, y)
    }

    private companion object {
        const val SCALE = 1.08f        // room at the edges for the movement: nothing past the picture ever shows
        const val DRIFT_X = 8f; const val DRIFT_Y = 5f
        const val PARALLAX_X = 14f; const val PARALLAX_Y = 7f
    }
}
