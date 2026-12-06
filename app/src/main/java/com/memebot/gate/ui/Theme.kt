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
    val bg = Color.parseColor("#07090D")
    val card = Color.parseColor("#0F131A")
    val card2 = Color.parseColor("#151A24")
    val text = Color.parseColor("#E6EDF3")
    val sub = Color.parseColor("#8B95A5")
    val faint = Color.parseColor("#5B6575")
    val line = Color.parseColor("#1E2532")
    val primary = Color.parseColor("#3B82F6")
    val primaryDark = Color.parseColor("#6366F1")
    val chip = Color.parseColor("#1A2030")
    val green = Color.parseColor("#22C55E")
    val greenBg = Color.parseColor("#0E2A19")
    val red = Color.parseColor("#EF4444")
    val redBg = Color.parseColor("#2B1215")
    val amber = Color.parseColor("#F59E0B")
    val amberBg = Color.parseColor("#2A1F0A")
    val cyan = Color.parseColor("#22D3EE")
    val cyanBg = Color.parseColor("#0A2630")
    val purple = Color.parseColor("#A78BFA")
    val purpleBg = Color.parseColor("#1D1733")
    val avatars = intArrayOf(
        Color.parseColor("#6366F1"), Color.parseColor("#0EA5E9"), Color.parseColor("#F97316"),
        Color.parseColor("#10B981"), Color.parseColor("#EC4899"), Color.parseColor("#8B5CF6"),
        Color.parseColor("#EAB308"), Color.parseColor("#14B8A6"),
    )
    fun pnl(v: Double) = if (v >= 0) green else red
    fun pnlBg(v: Double) = if (v >= 0) greenBg else redBg
    fun avatar(sym: String) = avatars[Math.abs(sym.hashCode()) % avatars.size]
}

fun alpha(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)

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
    background = rounded(C.card, dpf(16), dp(1), C.line)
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

/** Terminal görünümlü eş aralıklı yazı. */
fun Context.mono(s: String = "", size: Float = 12f, color: Int = C.text, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color)
    typeface = if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
    includeFontPadding = false
}

/** Çerçeveli, eş aralıklı küçük etiket (GİRİŞ, ÇIKIŞ, TARA ...). */
fun Context.tag(s: String, color: Int, size: Float = 10f) = mono(s, size, color, true).apply {
    background = rounded(alpha(color, 0x22), dpf(6), dp(1), alpha(color, 0x88))
    setPadding(dp(7), dp(3), dp(7), dp(3))
    gravity = Gravity.CENTER
}
