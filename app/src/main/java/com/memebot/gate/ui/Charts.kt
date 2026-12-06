package com.memebot.gate.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/** Bakiye kartındaki yumuşak çizgi grafik. */
class SparklineView(ctx: Context) : View(ctx) {
    var values: List<Double> = emptyList()
        set(v) { field = v; invalidate() }
    var lineColor = Color.WHITE
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2.2); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val v = if (values.size >= 2) values else listOf(1.0, 1.0)
        val mn = v.min(); val mx = v.max(); val rng = if (mx - mn < 1e-9) 1.0 else mx - mn
        val pad = h * 0.12f
        fun x(i: Int) = i * w / (v.size - 1)
        fun y(d: Double) = (h - pad - ((d - mn) / rng) * (h - 2 * pad)).toFloat()
        val p = Path(); p.moveTo(0f, y(v[0]))
        for (i in 1 until v.size) {
            val cx = (x(i - 1) + x(i)) / 2
            p.cubicTo(cx, y(v[i - 1]), cx, y(v[i]), x(i), y(v[i]))
        }
        val area = Path(p); area.lineTo(w, h); area.lineTo(0f, h); area.close()
        fill.shader = LinearGradient(0f, 0f, 0f, h, Color.argb(90, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP)
        canvas.drawPath(area, fill)
        line.color = lineColor
        canvas.drawPath(p, line)
        dot.color = lineColor
        canvas.drawCircle(w - context.dpf(3), y(v.last()), context.dpf(4), dot)
    }
}

/** İşlem kartı grafiği: fiyat çizgisi + giriş, kâr al (yeşil) ve zarar kes (kırmızı) seviyeleri. */
class TradeChartView(ctx: Context) : View(ctx) {
    var prices: List<Double> = emptyList()
    var entry = 0.0; var tp = 0.0; var sl = 0.0
    fun set(prices: List<Double>, entry: Double, tp: Double, sl: Double) {
        this.prices = prices; this.entry = entry; this.tp = tp; this.sl = sl; invalidate()
    }

    private val pricePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2); color = C.primary; strokeJoin = Paint.Join.ROUND
    }
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.4) }
    private val entryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1); color = C.faint
        pathEffect = DashPathEffect(floatArrayOf(ctx.dpf(4), ctx.dpf(4)), 0f)
    }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = ctx.dpf(10); isFakeBoldText = true }
    private val sideText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(10.5f); isFakeBoldText = true; textAlign = Paint.Align.RIGHT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.primary }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(50, 37, 99, 235) }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val ps = if (prices.size >= 2) prices else listOf(entry, if (prices.isEmpty()) entry else prices[0])
        val all = ps + listOf(tp, sl, entry)
        val mn = all.min(); val mx = all.max(); val rng = if (mx - mn < 1e-12) 1.0 else mx - mn
        val padY = context.dpf(10)
        fun y(d: Double) = (h - padY - ((d - mn) / rng) * (h - 2 * padY)).toFloat()
        val tagW = context.dpf(64)
        val plotL = tagW + context.dpf(6)

        // seviyeler
        canvas.drawLine(plotL, y(entry), w, y(entry), entryPaint)
        level(canvas, tp, C.green, "+%.1f%%".format((tp / entry - 1) * 100), y(tp), w, tagW)
        level(canvas, sl, C.red, "%.1f%%".format((sl / entry - 1) * 100), y(sl), w, tagW)

        // fiyat çizgisi
        val path = Path()
        ps.forEachIndexed { i, d ->
            val x = plotL + i * (w - plotL - context.dpf(6)) / (ps.size - 1)
            if (i == 0) path.moveTo(x, y(d)) else path.lineTo(x, y(d))
        }
        pricePaint.color = if (ps.last() >= entry) C.primary else C.amber
        canvas.drawPath(path, pricePaint)
        val lx = w - context.dpf(6); val ly = y(ps.last())
        halo.color = if (ps.last() >= entry) Color.argb(50, 37, 99, 235) else Color.argb(50, 245, 158, 11)
        dot.color = pricePaint.color
        canvas.drawCircle(lx, ly, context.dpf(7), halo)
        canvas.drawCircle(lx, ly, context.dpf(3.5f), dot)
    }

    private fun level(c: Canvas, v: Double, color: Int, label: String, yy: Float, w: Float, tagW: Float) {
        levelPaint.color = color
        c.drawLine(tagW, yy, w, yy, levelPaint)
        tagPaint.color = color
        val th = context.dpf(18)
        c.drawRoundRect(RectF(0f, yy - th / 2, tagW, yy + th / 2), context.dpf(5), context.dpf(5), tagPaint)
        val s = price(v).take(9)
        c.drawText(s, (tagW - tagText.measureText(s)) / 2, yy + context.dpf(3.5f), tagText)
        sideText.color = color
        val above = yy > context.dpf(24)
        c.drawText(label, w, if (above) yy - context.dpf(5) else yy + context.dpf(14), sideText)
    }
}
