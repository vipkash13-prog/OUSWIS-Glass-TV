package dev.koolest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

/**
 * The home's background as on the approved design: deep navy, with silk ribbons of blue (left), gold (across) and
 * deep red (right) flowing over the top. Drawn once per size into a bitmap (no work while the home animates).
 */
internal class WavesView(c: Context) : View(c) {
    private var cache: Bitmap? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cache?.recycle()
        cache = if (w > 0 && h > 0) Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).also { paint(Canvas(it), w.toFloat(), h.toFloat()) } else null
    }

    override fun onDraw(c: Canvas) { cache?.let { c.drawBitmap(it, 0f, 0f, null) } }

    private fun paint(c: Canvas, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // the night: navy, a little lighter at the top centre
        p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF102247.toInt(), 0xFF0B1834.toInt(), 0xFF070F24.toInt()), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        p.shader = RadialGradient(w * 0.5f, h * 0.05f, w * 0.55f, 0x553A6FD8, 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)

        // a ribbon: the band between two curves, shaded across, with a bright edge
        fun ribbon(y0: Float, y1: Float, thick: Float, x0: Float, x1: Float, lift: Float, colors: IntArray, edge: Int) {
            val top = Path().apply {
                moveTo(x0, y0)
                cubicTo(x0 + (x1 - x0) * 0.3f, y0 - lift, x0 + (x1 - x0) * 0.6f, y1 + lift, x1, y1)
            }
            val band = Path(top).apply {
                lineTo(x1, y1 + thick)
                cubicTo(x0 + (x1 - x0) * 0.6f, y1 + lift + thick * 1.4f, x0 + (x1 - x0) * 0.3f, y0 - lift + thick * 0.6f, x0, y0 + thick)
                close()
            }
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(x0, y0, x1, y1 + thick, colors, null, Shader.TileMode.CLAMP)
            c.drawPath(band, p)
            p.shader = null
            p.style = Paint.Style.STROKE
            p.strokeWidth = h * 0.003f
            p.color = edge
            c.drawPath(top, p)
        }
        // blue silk from the left
        ribbon(h * 0.02f, h * 0.30f, h * 0.10f, -w * 0.05f, w * 0.45f, h * 0.10f, intArrayOf(0x002A6BD8, 0x993A86F0.toInt(), 0x221E3F8F), 0x6680C4FF)
        ribbon(h * 0.12f, h * 0.36f, h * 0.06f, -w * 0.05f, w * 0.40f, h * 0.08f, intArrayOf(0x001E4FB8, 0x6631A3FF, 0x00000000), 0x4499D6FF)
        // deep red from the right
        ribbon(h * 0.42f, -h * 0.02f, h * 0.14f, w * 0.55f, w * 1.05f, h * 0.06f, intArrayOf(0x00000000, 0x99801430.toInt(), 0xCC9E1B3C.toInt()), 0x55FF7A8A)
        ribbon(h * 0.48f, h * 0.10f, h * 0.08f, w * 0.60f, w * 1.05f, h * 0.05f, intArrayOf(0x00000000, 0x775A0F2A, 0xAA7A1430.toInt()), 0x33FF9AA8)
        // gold across, over both
        ribbon(h * 0.36f, h * 0.02f, h * 0.035f, w * 0.30f, w * 0.95f, h * 0.10f, intArrayOf(0x00C99A3A, 0xCCE8C26A.toInt(), 0x66B8862E), 0xCCFFE3A0.toInt())
        ribbon(h * 0.40f, h * 0.08f, h * 0.018f, w * 0.35f, w * 1.0f, h * 0.08f, intArrayOf(0x00C99A3A, 0x99F2D08A.toInt(), 0x33B8862E), 0x99FFF0C8.toInt())
        ribbon(h * 0.05f, h * 0.24f, h * 0.02f, w * 0.05f, w * 0.48f, h * 0.06f, intArrayOf(0x00C99A3A, 0x88E8C26A.toInt(), 0x00000000), 0x88FFE3A0.toInt())
        // the lower part stays calm for the cards: a soft fade to the night
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, h * 0.38f, 0f, h * 0.62f, 0x000B1834, 0xE60B1834.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.38f, w, h, p)
    }
}
