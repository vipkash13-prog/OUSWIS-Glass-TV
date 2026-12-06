package dev.koolest

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

/**
 * The bottom bar's wave («مدرج الموجة»): one thin line, gold to violet, that lies still and rises in a soft crest under
 * the app in focus; only the crest moves, and only when the focus does.
 */
class WaveLine(context: Context) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private var crest = -1f      // the crest's x, -1: none (nothing in the bar has the focus)
    private var lift = 0f        // 0…1, how high the crest stands
    private var anim: ValueAnimator? = null

    /** Where the crest goes: the focused app's centre, or null when the bar loses the focus. */
    fun crestAt(x: Float?) {
        val fromX = if (crest < 0) (x ?: 0f) else crest
        val fromL = lift
        val toX = x ?: fromX
        val toL = if (x == null) 0f else 1f
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            addUpdateListener {
                val f = it.animatedValue as Float
                crest = fromX + (toX - fromX) * f
                lift = fromL + (toL - fromL) * f
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        line.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0x00E8C26A, 0xFFE8C26A.toInt(), 0xFFB98CFF.toInt(), 0x00B98CFF),
            floatArrayOf(0f, 0.25f, 0.8f, 1f), Shader.TileMode.CLAMP)
        glow.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(0x00E8C26A, 0x55E8C26A, 0x44B98CFF, 0x00B98CFF),
            floatArrayOf(0f, 0.25f, 0.8f, 1f), Shader.TileMode.CLAMP)
        line.strokeWidth = maxOf(2f, h * 0.06f)
        glow.strokeWidth = maxOf(6f, h * 0.22f)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val base = h * 0.78f                 // the still line
        val top = h * 0.18f                  // the crest's highest point
        val half = h * 2.4f                  // the crest's half width
        path.reset()
        path.moveTo(0f, base)
        if (crest >= 0 && lift > 0f) {
            val peak = base - (base - top) * lift
            path.lineTo(maxOf(0f, crest - half * 1.6f), base)
            path.cubicTo(crest - half * 0.6f, base, crest - half * 0.45f, peak, crest, peak)
            path.cubicTo(crest + half * 0.45f, peak, crest + half * 0.6f, base, minOf(w, crest + half * 1.6f), base)
        }
        path.lineTo(w, base)
        c.drawPath(path, glow)
        c.drawPath(path, line)
    }
}
