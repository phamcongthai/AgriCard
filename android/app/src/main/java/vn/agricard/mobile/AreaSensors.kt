package vn.agricard.mobile

import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

internal val sensorLabels = mapOf(
    "TEMP" to "Nhiệt độ", "HUMIDITY" to "Độ ẩm không khí",
    "SOIL" to "Độ ẩm đất", "LIGHT" to "Ánh sáng"
)
private val sampleTime = DateTimeFormatter.ofPattern("HH:mm:ss · dd/MM/yyyy")

internal fun sensorValue(reading: JSONObject?): String? {
    val value = reading?.optDouble("value") ?: return null
    if (!value.isFinite()) return null
    val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("vi-VN")).format(value)
    return (number + " " + reading.optString("unit")).trim()
}

internal fun sampleInstant(reading: JSONObject) = try {
    OffsetDateTime.parse(reading.optString("measured_at")).toInstant()
} catch (_: DateTimeParseException) {
    null
}

internal fun NativeUi.addSensorReadings(parent: LinearLayout, readings: JSONArray) {
    if (readings.length() == 0) {
        add(parent, text("Khu vực này chưa có cảm biến.", 14f, muted))
        return
    }
    for (i in 0 until readings.length()) {
        val reading = readings.getJSONObject(i)
        val type = reading.getString("type")
        val panel = panel(parent)
        add(panel, text(sensorLabels[type] ?: type, 14f, muted), 4)
        val measurement = sensorValue(reading)
        if (measurement == null) {
            add(panel, text("Chưa có số đo", 16f, muted), 0)
            continue
        }
        val line = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(text(measurement, 22f, dark, true), LinearLayout.LayoutParams(0, -2, 1f))
        val timestamp = sampleInstant(reading)?.atZone(ZoneId.systemDefault())?.format(sampleTime)
        if (timestamp != null) line.addView(text(timestamp, 12f, muted))
        add(panel, line, 0)
    }
}
