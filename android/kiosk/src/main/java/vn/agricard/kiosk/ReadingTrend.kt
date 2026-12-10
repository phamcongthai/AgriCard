package vn.agricard.kiosk

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.View
import org.json.JSONObject
import java.text.NumberFormat
import java.time.OffsetDateTime
import kotlin.math.ceil
import kotlin.math.floor

/** The API returns newest first. Plot elapsed time so gaps keep their relative width. */
internal class ReadingTrend(context: Context, latest: List<JSONObject>) : View(context) {
    private val samples = latest.asReversed()
    private val values = samples.map { it.getDouble("value") }
    private val times = samples.map {
        runCatching { OffsetDateTime.parse(it.getString("measured_at")).toInstant().toEpochMilli() }.getOrNull()
    }
    private val percent = samples.first().optString("unit") == "%"
    private val low = if (percent) minOf(0.0, floor(values.min())) else floor(values.min())
    private val high = if (percent) maxOf(100.0, ceil(values.max())) else maxOf(low + 1, ceil(values.max()))
    private val unit = samples.first().optString("unit")
    private val numbers = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    private val upper = numbers.format(high) + " " + unit
    private val lower = numbers.format(low) + " " + unit
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.k_primary)
        strokeWidth = 2.5f * density
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val rules = Paint().apply { color = context.getColor(R.color.k_border); strokeWidth = density }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.k_secondary)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = maxOf(label.measureText(upper), label.measureText(lower)) + 8 * density
        val right = width - 2 * density
        val top = label.textSize / 2 + density
        val bottom = height - top
        if (right <= left || top >= bottom) return
        canvas.drawText(upper, 0f, top - (label.ascent() + label.descent()) / 2, label)
        canvas.drawText(lower, 0f, bottom - (label.ascent() + label.descent()) / 2, label)
        for (y in listOf(top, (bottom + top) / 2, bottom)) canvas.drawLine(left, y, right, y, rules)
        val start = times.first()
        val end = times.last()
        path.reset()
        values.forEachIndexed { index, value ->
            val time = times[index]
            val fraction = if (time != null && start != null && end != null && end > start)
                (time - start).toDouble() / (end - start) else index.toDouble() / values.lastIndex
            val x = left + (right - left) * fraction.toFloat().coerceIn(0f, 1f)
            val y = bottom - (bottom - top) * ((value - low) / (high - low)).toFloat()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, line)
    }
}
