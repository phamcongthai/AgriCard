package vn.agricard.mobile

import android.text.method.PasswordTransformationMethod
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import kotlin.math.roundToInt

internal fun EditText.withPasswordToggle(label: String, tint: Int, eye: Int, eyeOff: Int): FrameLayout {
    fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    val input = this
    input.minHeight = maxOf(input.minHeight, dp(48))
    input.setPaddingRelative(input.paddingStart, input.paddingTop, dp(54), input.paddingBottom)
    val toggle = ImageButton(context).apply {
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        setBackgroundResource(ripple.resourceId)
        scaleType = ImageView.ScaleType.CENTER
        setColorFilter(tint)
        fun updateIcon(visible: Boolean) {
            setImageResource(if (visible) eyeOff else eye)
            contentDescription = if (visible) "Ẩn $label" else "Hiện $label"
        }
        updateIcon(false)
        setOnClickListener {
            val show = input.transformationMethod is PasswordTransformationMethod
            val start = input.selectionStart
            val end = input.selectionEnd
            input.transformationMethod = if (show) null else PasswordTransformationMethod.getInstance()
            if (start >= 0 && end >= 0) input.setSelection(start, end)
            updateIcon(show)
        }
    }
    return FrameLayout(context).apply {
        addView(input, FrameLayout.LayoutParams(-1, -2))
        addView(toggle, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(2)
        })
    }
}
