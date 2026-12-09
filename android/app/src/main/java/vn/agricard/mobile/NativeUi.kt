package vn.agricard.mobile

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.*

/** Small native Android view toolkit; colors match the admin and kiosk web. */
class NativeUi(val activity: Activity) {
    val green = Color.rgb(21, 128, 61)
    val dark = Color.rgb(20, 83, 45)
    val ink = Color.rgb(23, 43, 34)
    val muted = Color.rgb(103, 124, 113)
    val background = Color.rgb(247, 249, 245)
    fun dp(n: Int) = (n * activity.resources.displayMetrics.density).toInt()
    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun shape(color: Int, radius: Int = 18, border: Boolean = false) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (border) setStroke(dp(1), Color.rgb(220, 231, 218))
    }
    fun text(value: String, size: Float = 15f, color: Int = ink, bold: Boolean = false) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(), 1f)
    }
    fun add(parent: LinearLayout, child: View, gap: Int = 12) {
        parent.addView(child, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gap) })
    }
    fun panel(parent: LinearLayout, tinted: Boolean = false): LinearLayout = column().apply {
        background = shape(if (tinted) Color.rgb(232, 243, 233) else Color.WHITE, border = !tinted)
        setPadding(dp(20), dp(20), dp(20), dp(20)); add(parent, this, 16)
    }
    fun button(label: String, secondary: Boolean = false, action: () -> Unit) = Button(activity).apply {
        text = label; isAllCaps = false; textSize = 14f
        minHeight = dp(50); setPadding(dp(12), dp(8), dp(12), dp(8))
        setTextColor(if (secondary) dark else Color.WHITE)
        background = shape(if (secondary) Color.rgb(232, 243, 233) else green, 12)
        setOnClickListener { action() }
    }
    fun field(parent: LinearLayout, label: String, value: String = "", password: Boolean = false, numeric: Boolean = false): EditText {
        val input = EditText(activity).apply {
            id = View.generateViewId()
            isSaveEnabled = !password
            setText(value); textSize = 15f; setTextColor(ink); setSingleLine(true)
            inputType = when { password && numeric -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT }
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            background = shape(Color.WHITE, 10, true); setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = label
        }
        add(parent, text(label, 13f, muted, true).apply { labelFor = input.id }, 6)
        val field = if (password) {
            input.withPasswordToggle(label, muted, R.drawable.eye, R.drawable.eye_off)
        } else input
        add(parent, field, 16)
        return input
    }
}
