package com.memebot.gate.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Uygulamanın renk paleti ve küçük arayüz yardımcıları. */
object C {
    val bg = Color.parseColor("#F3F5FA")
    val card = Color.WHITE
    val text = Color.parseColor("#0F172A")
    val sub = Color.parseColor("#64748B")
    val faint = Color.parseColor("#94A3B8")
    val line = Color.parseColor("#E2E8F0")
    val primary = Color.parseColor("#2563EB")
    val primaryDark = Color.parseColor("#4338CA")
    val chip = Color.parseColor("#EEF2FF")
    val green = Color.parseColor("#16A34A")
    val greenBg = Color.parseColor("#DCFCE7")
    val red = Color.parseColor("#DC2626")
    val redBg = Color.parseColor("#FEE2E2")
    val amber = Color.parseColor("#F59E0B")
    val amberBg = Color.parseColor("#FEF3C7")
    val avatars = intArrayOf(
        Color.parseColor("#6366F1"), Color.parseColor("#0EA5E9"), Color.parseColor("#F97316"),
        Color.parseColor("#10B981"), Color.parseColor("#EC4899"), Color.parseColor("#8B5CF6"),
        Color.parseColor("#EAB308"), Color.parseColor("#14B8A6"),
    )
    fun pnl(v: Double) = if (v >= 0) green else red
    fun pnlBg(v: Double) = if (v >= 0) greenBg else redBg
    fun avatar(sym: String) = avatars[Math.abs(sym.hashCode()) % avatars.size]
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Number): Float = v.toFloat() * resources.displayMetrics.density

fun rounded(color: Int, radius: Float, strokeW: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (strokeW > 0) setStroke(strokeW, strokeColor)
}

fun gradient(radius: Float, vararg colors: Int) =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { cornerRadius = radius }

fun Context.text(s: String = "", size: Float = 14f, color: Int = C.text, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color)
    typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    includeFontPadding = false
}

fun Context.vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
fun Context.hbox() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

fun Context.card(pad: Int = 16) = vbox().apply {
    background = rounded(C.card, dpf(20))
    elevation = dpf(1.5)
    setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
}

/** Küçük renkli etiket (chip / pill). */
fun Context.pill(s: String, fg: Int, bgColor: Int, size: Float = 12f) = text(s, size, fg, true).apply {
    background = rounded(bgColor, dpf(50))
    setPadding(dp(10), dp(5), dp(10), dp(5))
}

/** Coin baş harfleriyle yuvarlak avatar. */
fun Context.avatar(sym: String, sizeDp: Int = 40) = text(sym.take(2), 13f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(C.avatar(sym)) }
    layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
}

fun Context.lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT,
               weight: Float = 0f, top: Int = 0, end: Int = 0, bottom: Int = 0, start: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(start), dp(top), dp(end), dp(bottom)) }

fun Context.spacer(wDp: Int = 0, hDp: Int = 0) = View(this).apply {
    layoutParams = LinearLayout.LayoutParams(if (wDp == 0) 0 else dp(wDp), dp(hDp), if (wDp == 0) 1f else 0f)
}

fun price(x: Double): String = when {
    x >= 1000 -> "%,.2f".format(x)
    x >= 1 -> "%.4f".format(x)
    else -> "%.8g".format(x)
}
fun money(x: Double) = "$" + "%,.2f".format(x)
fun signed(x: Double) = (if (x >= 0) "+" else "−") + "$" + "%,.2f".format(Math.abs(x))
fun pct(x: Double) = "%+.2f%%".format(x)
fun ago(ms: Long): String {
    val m = (System.currentTimeMillis() - ms) / 60000
    return when { m < 1 -> "şimdi"; m < 60 -> "${m}dk"; m < 1440 -> "${m / 60}sa ${m % 60}dk"; else -> "${m / 1440}g" }
}
