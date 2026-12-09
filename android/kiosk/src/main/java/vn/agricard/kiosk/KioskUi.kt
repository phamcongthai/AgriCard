package vn.agricard.kiosk

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import vn.agricard.mobile.withPasswordToggle

internal class KioskUi(val ctx: Context) {
    fun dp(n: Int) = (n * ctx.resources.displayMetrics.density + 0.5f).toInt()
    fun color(id: Int) = ctx.getColor(id)
    val bg get() = color(R.color.k_background)
    val surface get() = color(R.color.k_surface)
    val ink get() = color(R.color.k_ink)
    val muted get() = color(R.color.k_secondary)
    val primary get() = color(R.color.k_primary)
    val tint get() = color(R.color.k_tint)
    val border get() = color(R.color.k_border)
    val forest get() = color(R.color.k_forest)
    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    fun pad(v: View, x: Int, y: Int = x) = v.setPadding(dp(x), dp(y), dp(x), dp(y))
    fun shape(fill: Int, radius: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    fun text(s: String, size: Int = 15, tone: Int = ink, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size.toFloat(); setTextColor(tone)
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
        includeFontPadding = true; setLineSpacing(dp(1).toFloat(), 1f)
    }
    fun heading(s: String, size: Int = 25, tone: Int = ink) = text(s, size, tone, true).apply {
        typeface = Typeface.DEFAULT_BOLD
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }
    fun icon(id: Int, tone: Int, size: Int = 24) = ImageView(ctx).apply {
        setImageResource(id); setColorFilter(tone)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun add(parent: LinearLayout, child: View, after: Int = 0) {
        parent.addView(child, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(after) })
    }
    fun grow(row: LinearLayout, v: View, left: Int = 0, right: Int = 0) {
        row.addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(left); marginEnd = dp(right)
        })
    }
    fun line(parent: LinearLayout) {
        parent.addView(View(ctx).apply { setBackgroundColor(border) }, -1, dp(1))
    }
    fun clickable(v: View, fill: Int, radius: Int = 12, stroke: Int? = null, onClick: () -> Unit) {
        v.background = RippleDrawable(ColorStateList.valueOf(0x260F824E), shape(fill, radius, stroke), null)
        v.isFocusable = true
        v.setOnClickListener { onClick() }
    }
    fun button(label: String, filled: Boolean = false, onClick: () -> Unit) = Button(ctx).apply {
        text = label; textSize = 15f; isAllCaps = false; minHeight = dp(48); minimumHeight = dp(48)
        setTextColor(if (filled) color(R.color.k_on_primary) else primary)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        clickable(this, if (filled) primary else tint, 12, onClick = onClick)
        pad(this, 14, 8)
    }
    fun navRow(parent: LinearLayout, label: String, glyph: Int, onClick: () -> Unit) {
        val r = row()
        clickable(r, surface, 12, border, onClick)
        pad(r, 16, 12); r.minimumHeight = dp(52)
        r.addView(icon(glyph, primary, 22)); grow(r, text(label, 16, ink, true), 14, 6)
        r.addView(icon(R.drawable.k_next, muted, 18))
        add(parent, r, 8)
    }
    fun field(parent: LinearLayout, label: String, value: String = "", numeric: Boolean = false,
              password: Boolean = false): EditText {
        val input = EditText(ctx).apply {
            id = View.generateViewId(); isSingleLine = true
            inputType = when {
                password -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            setText(value); textSize = 18f; setTextColor(ink)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false; contentDescription = label
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(surface, 10, primary))
                addState(intArrayOf(), shape(surface, 10, border))
            }
            minHeight = dp(52); pad(this, 14, 10)
        }
        add(parent, text(label, 14, ink, true).apply { labelFor = input.id }, 5)
        val field = if (password) {
            input.withPasswordToggle(label, muted, R.drawable.eye, R.drawable.eye_off)
        } else input
        add(parent, field, 18)
        return input
    }

}
