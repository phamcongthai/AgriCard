package vn.agricard.kiosk

import android.widget.LinearLayout
import org.json.JSONObject

internal class HistoryPages(private val ui: KioskUi) {
    fun readings(p: LinearLayout, rows: List<JSONObject>, metric: String, limit: Int,
                 select: (String) -> Unit, more: () -> Unit) {
        for (pair in sensorNames.entries.chunked(2)) {
            val r = ui.row()
            pair.forEachIndexed { i, (key, label) ->
                val btn = ui.button(label, key == metric) { select(key) }
                btn.isSelected = key == metric
                ui.grow(r, btn, if (i == 0) 0 else 8)
            }
            ui.add(p, r, 8)
        }
        val samples = rows.filter { it.optString("type") == metric }
        if (samples.isEmpty()) {
            ui.add(p, ui.text("Chưa có số đo.", tone = ui.muted), 16)
            return
        }
        val plot = ui.column().apply { background = ui.shape(ui.surface, 14, ui.border); ui.pad(this, 16) }
        ui.add(plot, ui.text("Số đo gần nhất", 14, ui.muted))
        ui.add(plot, ui.heading(reading(samples.first()), 28))
        ui.add(plot, ui.text(localTime(samples.first().optString("measured_at"), seconds = true), 14, ui.muted), 8)
        val recent = samples.filter { it.optDouble("value").isFinite() }.take(30)
        if (recent.size > 1) {
            val chart = ReadingTrend(ui.ctx, recent)
            chart.contentDescription = "Biểu đồ " + sensorNames.getValue(metric) + ", " + recent.size + " số đo"
            plot.addView(chart, LinearLayout.LayoutParams(-1, ui.dp(88)))
            val range = ui.row()
            ui.grow(range, ui.text(localTime(recent.last().optString("measured_at"), true).substringBefore(" ·"), 13, ui.muted))
            range.addView(ui.text(localTime(recent.first().optString("measured_at"), true).substringBefore(" ·"), 13, ui.muted))
            ui.add(plot, range)
        }
        ui.add(p, plot, 20)
        ui.add(p, ui.heading("Các lần đo", 19), 8)
        for (entry in samples.take(limit)) {
            val row = ui.row()
            ui.pad(row, 2, 10)
            ui.grow(row, ui.text(localTime(entry.optString("measured_at"), seconds = true), 15, ui.muted))
            row.addView(ui.text(reading(entry), 16, ui.ink, true))
            ui.add(p, row)
            ui.line(p)
        }
        if (samples.size > limit) ui.add(p, ui.button("Xem thêm số đo", onClick = more), 8)
    }

    fun logs(p: LinearLayout, rows: List<JSONObject>, limit: Int, more: () -> Unit) {
        if (rows.isEmpty()) ui.add(p, ui.text("Chưa có thao tác.", tone = ui.muted), 18)
        for (entry in rows.take(limit)) {
            val panel = ui.column()
            ui.pad(panel, 14, 12)
            panel.background = ui.shape(ui.surface, 12, ui.border)
            val op = entry.getString("action")
            val result = entry.getString("status")
            val who = if (entry.isNull("full_name")) "Hệ thống" else entry.getString("full_name")
            val row = ui.row()
            ui.grow(row, ui.text(actions[op] ?: op, 17, ui.ink, true), right = 8)
            val rejected = result in listOf("FAILED", "REJECTED")
            val label = ui.text(statuses[result] ?: result, 13,
                if (rejected) ui.color(R.color.k_danger) else ui.primary, true)
            label.background = ui.shape(if (rejected) ui.color(R.color.k_danger_bg) else ui.tint, 8)
            ui.pad(label, 8, 4)
            row.addView(label)
            ui.add(panel, row, 6)
            if (!entry.isNull("device_name")) ui.add(panel, ui.text(entry.getString("device_name"), 15), 2)
            ui.add(panel, ui.text(localTime(entry.optString("created_at")) + " · " + who, 14, ui.muted))
            ui.add(p, panel, 8)
        }
        if (rows.size > limit) ui.add(p, ui.button("Xem thêm thao tác", onClick = more), 8)
    }

    private companion object {
        val statuses = mapOf("SUCCESS" to "Thành công", "FAILED" to "Thất bại", "SENT" to "Đã gửi",
            "REJECTED" to "Từ chối", "SUPERSEDED" to "Đã thay thế")
        val actions = mapOf("ON" to "Bật", "OFF" to "Tắt", "AUTO" to "Cấu hình tự động",
            "IRRIGATE" to "Tưới hẹn giờ", "IRRIGATION_END" to "Kết thúc tưới", "AUTO_START" to "Bắt đầu tưới tự động",
            "AUTO_END" to "Kết thúc tưới tự động", "DENIED" to "Từ chối quyền")
    }
}
