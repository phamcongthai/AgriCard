package vn.agricard.kiosk

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun JSONArray.rows() = (0 until length()).map { getJSONObject(it) }
internal val sensorNames = mapOf("TEMP" to "Nhiệt độ", "HUMIDITY" to "Độ ẩm không khí",
    "SOIL" to "Độ ẩm đất", "LIGHT" to "Ánh sáng")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm · dd/MM")
private val sampleFormat = DateTimeFormatter.ofPattern("HH:mm:ss · dd/MM")
internal fun localTime(value: String, seconds: Boolean = false): String = runCatching {
    OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).format(if (seconds) sampleFormat else timeFormat)
}.getOrDefault("—")

internal fun reading(row: JSONObject?): String = if (row == null || row.isNull("value")) "—"
    else (row.getString("value") + " " + row.optString("unit")).trim()

internal class Dashboard(private val activity: KioskActivity, private val ui: KioskUi) {
    private val root = ui.column()
    private val header = ui.row()
    private val scroll = ScrollView(activity)
    private val content = ui.column()
    private val footer = ui.column()
    private val status = ui.text("", 14)
    private var page = Page.AREAS
    private val offsets = mutableMapOf<Page, Int>()
    private var offsetGeneration = 0

    init {
        root.fitsSystemWindows = true
        root.setBackgroundColor(ui.bg)
        ui.pad(header, 16, 6)
        header.minimumHeight = ui.dp(60)
        header.setBackgroundColor(ui.surface)
        ui.add(root, header)
        ui.line(root)
        ui.pad(status, 20, 8)
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        status.visibility = View.GONE
        ui.add(root, status)
        content.isFocusableInTouchMode = true
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        footer.setBackgroundColor(ui.surface)
        ui.add(root, footer)
        root.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            if (r-l != oldR-oldL) {
                val side = maxOf(ui.dp(18), (r-l-ui.dp(800))/2)
                content.setPadding(side, ui.dp(20), side, ui.dp(20))
                footer.setPadding(side, ui.dp(10), side, ui.dp(10))
            }
        }
        activity.setContentView(root)
    }

    fun enter(next: Page, signedIn: Boolean, returning: Boolean) {
        offsets[page] = scroll.scrollY
        offsetGeneration++
        activity.currentFocus?.let {
            activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
        }
        content.requestFocus()
        page = next
        header.removeAllViews()
        footer.removeAllViews()
        footer.visibility = View.GONE
        message()
        if (next == Page.AREAS) {
            header.addView(ui.icon(R.drawable.k_leaf, ui.primary))
            ui.grow(header, ui.heading("AgriCard Kiosk", 20), 8, 8)
            if (signedIn) header.addView(ui.button("Đổi PIN", onClick = activity::changePin))
            primary(if (signedIn) "Hoàn tất" else "Kết nối thẻ ảo",
                if (signedIn) activity::logout else activity::connect)
        } else {
            val up = ui.row()
            ui.clickable(up, ui.surface, onClick = activity::back)
            up.minimumHeight = ui.dp(48)
            up.addView(ui.icon(R.drawable.k_back, ui.primary, 20))
            up.addView(ui.text("Quay lại", 15, ui.primary, true))
            up.contentDescription = "Quay lại"
            header.addView(up)
            ui.grow(header, ui.text("AgriCard Kiosk", 16, ui.muted, true).apply { gravity = Gravity.END })
        }
        scroll.scrollTo(0, 0)
        val offset = if (returning) offsets[next] ?: 0 else 0
        if (offset > 0) restore(offset)
    }

    private fun restore(offset: Int) {
        val generation = offsetGeneration
        scroll.post { if (generation == offsetGeneration) scroll.scrollTo(0, offset) }
    }

    fun clearOffsets() = offsets.clear()

    fun primary(label: String, action: () -> Unit) {
        footer.removeAllViews()
        footer.visibility = View.VISIBLE
        ui.add(footer, ui.button(label, true, action))
    }

    private val hideMessage = Runnable { status.visibility = View.GONE }

    fun message(s: String = "", error: Boolean = false, transient: Boolean = false) {
        status.removeCallbacks(hideMessage)
        status.text = s
        status.setBackgroundColor(if (error) ui.color(R.color.k_danger_bg) else ui.tint)
        status.setTextColor(if (error) ui.color(R.color.k_danger) else ui.ink)
        status.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        if (transient) status.postDelayed(hideMessage, 5000)
    }

    fun body(preserve: Boolean = false, build: (LinearLayout) -> Unit) {
        val y = scroll.scrollY
        content.removeAllViews()
        build(content)
        if (preserve && y > 0) restore(y)
    }

    fun title(p: LinearLayout, title: String, subtitle: String = "") {
        ui.add(p, ui.heading(title, 28), if (subtitle.isEmpty()) 18 else 3)
        if (subtitle.isNotEmpty()) ui.add(p, ui.text(subtitle, 15, ui.muted), 18)
    }

    fun section(p: LinearLayout, label: String) = ui.add(p, ui.heading(label, 19), 10)

    fun areas(p: LinearLayout, areas: List<JSONObject>, name: String?, loading: Boolean) {
        val hero = ui.column()
        hero.background = ui.shape(ui.forest, 18)
        ui.pad(hero, 22, 20)
        ui.add(hero, ui.heading(if (name == null) "Hệ thống trang trại thông minh" else "Khu vực được cấp",
            28, android.graphics.Color.WHITE), 6)
        ui.add(hero, ui.text(name ?: "Trang trại An nhiên", 15, ui.color(R.color.k_mist), true), 4)
        if (!loading) {
            ui.add(hero, ui.text("${areas.size} khu vực", 15, ui.color(R.color.k_lime)))
        }
        ui.add(p, hero, 22)
        section(p, "Danh sách khu vực")
        if (areas.isEmpty()) ui.add(p, ui.text(when {
            loading -> "Đang tải khu vực…"
            name == null -> "Chưa có khu vực."
            else -> "Bạn chưa được cấp khu vực."
        }, tone = ui.muted))
        val columns = if (activity.resources.configuration.screenWidthDp >= 650) 2 else 1
        for (group in areas.chunked(columns)) {
            val row = ui.row().apply { gravity = Gravity.TOP }
            group.forEachIndexed { i, area -> ui.grow(row, areaCard(area), if (i == 0) 0 else 12) }
            if (group.size < columns) ui.grow(row, View(activity), 12)
            ui.add(p, row, 12)
        }
    }

    private fun areaCard(area: JSONObject): View {
        val card = ui.column()
        val name = area.getString("name")
        ui.clickable(card, ui.surface, 14, ui.border) { activity.openArea(area.getLong("id")) }
        ui.pad(card, 16, 14)
        val top = ui.row()
        val (glyph, role, tint) = when {
            name.contains("kính", true) -> Triple(R.drawable.k_house, R.color.k_primary, R.color.k_tint)
            name.contains("cây", true) -> Triple(R.drawable.k_orchard, R.color.k_soil, R.color.k_sand)
            else -> Triple(R.drawable.k_field, R.color.k_water, R.color.k_aqua)
        }
        val badge = ui.row().apply { background = ui.shape(ui.color(tint), 10); ui.pad(this, 8) }
        badge.addView(ui.icon(glyph, ui.color(role), 24))
        top.addView(badge)
        ui.grow(top, ui.heading(name, 19), 12, 4)
        top.addView(ui.icon(R.drawable.k_next, ui.muted, 18))
        ui.add(card, top, 12)
        ui.line(card)
        val metrics = ui.row()
        metrics.setPadding(0, ui.dp(10), 0, 0)
        val rows = area.getJSONArray("readings").rows().associateBy { it.getString("type") }
        for (key in listOf("TEMP", "SOIL")) {
            val block = ui.column()
            ui.add(block, ui.text(sensorNames.getValue(key), 13, ui.muted))
            ui.add(block, ui.text(reading(rows[key]), 17, ui.ink, true))
            ui.grow(metrics, block)
        }
        ui.add(card, metrics)
        return card
    }

    fun detail(p: LinearLayout, area: JSONObject, signed: Boolean) {
        title(p, area.getString("name"))
        section(p, "Cảm biến hiện tại")
        val rows = area.getJSONArray("readings").rows().associateBy { it.getString("type") }
        for (keys in sensorNames.keys.chunked(2)) {
            val row = ui.row()
            keys.forEachIndexed { i, key ->
                val metric = ui.column().apply { background = ui.shape(ui.tint); ui.pad(this, 13, 10) }
                ui.add(metric, ui.text(sensorNames.getValue(key), 13, ui.muted))
                ui.add(metric, ui.text(reading(rows[key]), 22, ui.ink, true))
                ui.grow(row, metric, if (i > 0) 8 else 0)
            }
            ui.add(p, row, 8)
        }
        ui.navRow(p, "Lịch sử cảm biến", R.drawable.k_chart, activity::history)
        if (signed) ui.navRow(p, "Lịch sử thao tác", R.drawable.k_log, activity::logs)
        val devices = area.getJSONArray("devices").rows()
        section(p, "Thiết bị")
        if (devices.isEmpty()) ui.add(p, ui.text("Khu vực này chưa có thiết bị.", tone = ui.muted))
        val permissions = area.optJSONArray("permissions")?.rows()?.map { it.getString("action") }.orEmpty()
        for (device in devices) {
            val tile = ui.column().apply { background = ui.shape(ui.surface, 12, ui.border); ui.pad(this, 14) }
            val type = device.getString("type")
            val name = device.getString("name")
            val on = device.getBoolean("state")
            val online = device.getBoolean("online")
            val state = if (!online) "Mất kết nối" else (if (on) "Đang bật" else "Đang tắt") +
                if (device.optBoolean("auto_enabled")) " · Tự động" else ""
            val row = ui.row()
            row.addView(ui.icon(if (type == "PUMP") R.drawable.k_pump else R.drawable.k_light, ui.primary))
            val desc = ui.column()
            ui.add(desc, ui.text(name, 16, ui.ink, true))
            ui.add(desc, ui.text(state, 14, ui.muted))
            ui.grow(row, desc, 12, 5)
            if (signed && type in permissions) {
                val toggle = if (on) "Tắt" else "Bật"
                row.addView(ui.button(toggle) { activity.command(device, if (on) "OFF" else "ON") }.apply {
                    isEnabled = online; alpha = if (online) 1f else 0.5f; contentDescription = "$toggle $name"
                })
            }
            ui.add(tile, row)
            if (signed && type == "PUMP") {
                fun option(label: String, auto: Boolean) {
                    val btn = ui.button(label) { activity.irrigation(device, auto) }
                    btn.isEnabled = online; btn.alpha = if (online) 1f else 0.5f
                    tile.addView(btn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
                }
                if ("PUMP" in permissions) option("Tưới hẹn giờ", false)
                if ("AUTO" in permissions) option("Cấu hình tưới tự động", true)
            }
            ui.add(p, tile, 8)
        }
    }
}
