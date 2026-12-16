package vn.agricard.kiosk

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.CheckBox
import android.widget.LinearLayout
import org.json.JSONObject
import vn.agricard.mobile.ApiClient
import vn.agricard.mobile.ApiFailure
import java.util.concurrent.Executors

internal enum class Page { AREAS, AREA, HISTORY, LOGS, CARDS, VERIFY, PIN, TIMER, AUTO }

private data class PendingCommand(val id: Long, val areaId: Long, val deviceName: String, val label: String)

class KioskActivity : Activity() {
    private lateinit var ui: KioskUi
    private lateinit var screen: Dashboard
    private lateinit var api: ApiClient
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var active = false
    private var busy = false
    private var refreshing = false
    private var refreshFailed = false
    private var pendingCommand: PendingCommand? = null
    private val refreshCommand = Runnable { refresh() }
    private var loadedAreas = false
    private var name: String? = null
    private var areas = emptyList<JSONObject>()
    private var areaId: Long? = null
    private val area get() = areas.find { it.getLong("id") == areaId }
    private var deviceId: Long? = null
    private val device get() = area?.getJSONArray("devices")?.rows()?.find { it.getLong("id") == deviceId }
    private var card: JSONObject? = null
    private val nfc by lazy { NfcAdapter.getDefaultAdapter(this) }
    private val reader = NfcAdapter.ReaderCallback { tag: Tag ->
        val result = runCatching { NfcRecords.read(tag) }
        main.post {
            if (!active || page != Page.CARDS || name != null) return@post
            result.onSuccess {
                card = JSONObject().put("record", it)
                go(Page.VERIFY)
            }.onFailure { screen.message(it.message ?: "Cannot read the NFC card.", true) }
        }
    }
    private val trail = mutableListOf(Page.AREAS)
    private val page get() = trail.last()
    private var generation = 0
    private var listRows = emptyList<JSONObject>()
    private var listLoaded = false
    private var metric = "SOIL"
    private var limit = 25
    private var systemBack: OnBackInvokedCallback? = null
    private var dialog: AlertDialog? = null
    private var idleWarning = false
    private var lastInput = 0L
    private var lastTouch = 0L

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui = KioskUi(this)
        val server = getSharedPreferences("agricard", 0).getString("server", null)
        api = ApiClient(server?.takeIf { it.isNotBlank() } ?: BuildConfig.API_BASE_URL)
        screen = Dashboard(this, ui)
        enter()
        if (!networkAllowed()) requestNetwork()
    }

    private fun networkAllowed() = true

    private fun requestNetwork() {
        if (Build.VERSION.SDK_INT >= 37) requestPermissions(arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), 1)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 1) return
        if (networkAllowed()) {
            refresh()
            if (page in listOf(Page.CARDS, Page.HISTORY, Page.LOGS) && !listLoaded) loadList()
        } else screen.message("Cho phép AgriCard Kiosk truy cập mạng nội bộ để kết nối máy chủ.", true)
    }

    override fun onResume() {
        super.onResume()
        nfc?.enableReaderMode(this, reader, NfcAdapter.FLAG_READER_NFC_A, null)
    }

    override fun onPause() {
        nfc?.disableReaderMode(this)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        active = true
        main.post(poll)
    }

    override fun onStop() {
        active = false
        main.removeCallbacks(poll)
        resetSession()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        super.onDestroy()
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!active) return
            refresh()
            main.postDelayed(this, 8000)
        }
    }

    // Polls only read data. Only a real user interaction renews the server session.
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) interacted()
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) interacted()
        return super.dispatchKeyEvent(event)
    }

    private fun interacted() {
        if (name == null || idleWarning || !active) return
        lastInput = SystemClock.elapsedRealtime()
        main.removeCallbacks(warn)
        main.removeCallbacks(expire)
        main.postDelayed(warn, 120_000)
        main.postDelayed(expire, 135_000)
        main.removeCallbacks(touch)
        main.postDelayed(touch, (lastTouch + 5000 - lastInput).coerceAtLeast(0))
    }

    private val touch = Runnable {
        lastTouch = SystemClock.elapsedRealtime()
        val client = api
        if (client.token.isNotEmpty()) io.execute {
            try {
                client.call("/kiosk/touch", JSONObject())
            } catch (e: ApiFailure) {
                main.post { if (client === api && active) failure(e) }
            } catch (_: java.io.IOException) {
                // Local idle expiry still applies while disconnected.
            }
        }
    }
    private val warn = Runnable {
        idleWarning = true
        val warning = AlertDialog.Builder(this).setTitle("Bạn vẫn đang sử dụng kiosk?")
            .setMessage("Phiên sẽ kết thúc sau 15 giây.")
            .setPositiveButton("Tiếp tục") { _, _ -> idleWarning = false; interacted() }
            .setNegativeButton("Hoàn tất") { _, _ -> logout() }
            .setCancelable(false).create()
        dialog = warning
        warning.setOnDismissListener { if (dialog === warning) dialog = null }
        warning.show()
    }
    private val expire = Runnable { logout() }

    private fun home() {
        trail.clear()
        trail.add(Page.AREAS)
        areaId = null
        deviceId = null
        card = null
        screen.clearOffsets()
        enter()
    }

    private fun resetSession() {
        val previous = api
        api = ApiClient(previous.server)
        name = null
        areas = emptyList()
        loadedAreas = false
        refreshing = false
        refreshFailed = false
        idleWarning = false
        main.removeCallbacks(touch)
        main.removeCallbacks(warn)
        main.removeCallbacks(expire)
        dialog?.dismiss()
        home()
        if (previous.token.isNotEmpty()) revoke(previous)
    }

    private fun revoke(client: ApiClient) {
        // A login can finish after the Activity and its request executor have closed.
        Thread { runCatching { client.call("/auth/logout", JSONObject()) } }.start()
    }

    internal fun logout() {
        resetSession()
        refresh()
    }

    private fun failure(e: Throwable) {
        if (name != null && e is ApiFailure && e.status in listOf(401, 403)) logout()
        screen.message(if (e is ApiFailure) e.message.orEmpty()
            else "Không kết nối được máy chủ. Kiểm tra mạng và địa chỉ máy chủ.", true)
    }

    private fun <T> action(work: (ApiClient) -> T, discarded: (T) -> Unit = {}, done: (T) -> Unit) {
        if (busy || !active) return
        if (!networkAllowed()) { requestNetwork(); return }
        val client = api
        val route = generation
        busy = true
        screen.message("Đang xử lý…")
        io.execute {
            val result = runCatching { work(client) }
            main.post {
                if (client !== api || route != generation || !active) {
                    result.onSuccess(discarded)
                    return@post
                }
                busy = false
                screen.message()
                result.onSuccess(done).onFailure(::failure)
            }
        }
    }

    private fun refresh() {
        if (!active || refreshing || busy || !networkAllowed()) return
        refreshing = true
        val client = api
        val pending = pendingCommand
        val path = if (name == null) "/public/areas" else "/kiosk/areas"
        io.execute {
            val result = runCatching {
                // Read the receipt first so the device snapshot includes any confirmed change.
                val status = pending?.let { command ->
                    client.callArray("/kiosk/logs/${command.areaId}").rows()
                        .find { it.getLong("id") == command.id }?.getString("status")
                }
                status to client.callArray(path).rows()
            }
            main.post {
                if (client !== api || !active) return@post
                refreshing = false
                result.onSuccess { (status, fresh) ->
                    areas = fresh
                    loadedAreas = true
                    if (refreshFailed && !busy) screen.message()
                    refreshFailed = false
                    when {
                        areaId != null && area == null -> home()
                        page in listOf(Page.TIMER, Page.AUTO) && !canIrrigate() -> back()
                        page == Page.AREAS || page == Page.AREA -> {
                            paint(true)
                            if (pending != null && pending === pendingCommand) showReceipt(pending, status)
                        }
                    }
                }.onFailure {
                    refreshFailed = true
                    failure(it)
                }
            }
        }
    }

    private fun canIrrigate(): Boolean {
        val permission = if (page == Page.AUTO) "AUTO" else "PUMP"
        return name != null && device?.optBoolean("online") == true &&
            area?.optJSONArray("permissions")?.rows()?.any { it.optString("action") == permission } == true
    }

    private fun go(next: Page) {
        trail.add(next)
        enter()
    }

    internal fun back() {
        if (trail.size < 2) return
        trail.removeAt(trail.lastIndex)
        if (page == Page.AREAS) areaId = null
        if (page != Page.VERIFY) card = null
        if (page == Page.AREA) deviceId = null
        enter(returning = true)
    }

    @Deprecated("Legacy Android back dispatch")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (trail.size > 1) back() else super.onBackPressed()
    }

    private fun enter(returning: Boolean = false) {
        generation++
        clearCommandFeedback()
        busy = false
        limit = 25
        listRows = emptyList()
        listLoaded = false
        if (Build.VERSION.SDK_INT >= 33) {
            systemBack?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            systemBack = if (trail.size > 1) OnBackInvokedCallback { back() } else null
            systemBack?.let { onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) }
        }
        screen.enter(page, name != null, returning)
        paint()
        if (page in listOf(Page.HISTORY, Page.LOGS)) loadList()
    }

    private fun loadList() {
        val path = when (page) {
            Page.HISTORY -> (if (name == null) "/public/readings/" else "/kiosk/readings/") + areaId
            Page.LOGS -> "/kiosk/logs/$areaId"
            else -> return
        }
        action({ it.callArray(path).rows() }) {
            listRows = it
            listLoaded = true
            paint(true)
        }
    }

    private fun paint(preserve: Boolean = false) = screen.body(preserve) { p ->
        when (page) {
            Page.AREAS -> screen.areas(p, areas, name, !loadedAreas)
            Page.AREA -> area?.let { screen.detail(p, it, name != null) }
            Page.PIN -> pinPage(p)
            Page.VERIFY -> card?.let { verifyPage(p, it) }
            Page.AUTO, Page.TIMER -> device?.let { irrigationPage(p, it, page == Page.AUTO) }
            Page.CARDS, Page.LOGS, Page.HISTORY -> listPage(p)
        }
    }

    private fun listPage(p: LinearLayout) {
        val title = when (page) {
            Page.CARDS -> "Scan NFC card"
            Page.LOGS -> "Action history"
            else -> "Sensor history"
        }
        screen.title(p, title, if (page == Page.CARDS) "Tap the physical card, then enter PIN."
            else area?.optString("name").orEmpty())
        if (page == Page.CARDS) {
            ui.add(p, ui.text("Tap an NTAG215 card on the back of this phone."))
            return
        }
        if (listLoaded) {
            when (page) {
                Page.HISTORY -> HistoryPages(ui).readings(p, listRows, metric, limit,
                    { metric = it; limit = 25; paint() }, ::more)
                Page.LOGS -> HistoryPages(ui).logs(p, listRows, limit, ::more)
                else -> Unit
            }
        }
        ui.add(p, ui.button("Làm mới", onClick = ::loadList))
    }

    private fun more() {
        limit += 25
        paint(true)
    }

    internal fun openArea(id: Long) {
        if (areas.none { it.getLong("id") == id }) return
        areaId = id
        go(Page.AREA)
    }
    internal fun connect() {
        if (nfc == null || nfc?.isEnabled != true) {
            screen.message("Please enable NFC on this Android phone.", true)
        } else go(Page.CARDS)
    }
    internal fun changePin() { if (name != null) go(Page.PIN) }
    internal fun history() { metric = "SOIL"; go(Page.HISTORY) }
    internal fun logs() { if (name != null) go(Page.LOGS) }
    internal fun irrigation(device: JSONObject, auto: Boolean) {
        deviceId = device.getLong("id")
        go(if (auto) Page.AUTO else Page.TIMER)
    }

    private fun pinField(fields: LinearLayout, label: String) =
        ui.field(fields, label, password = true, numeric = true).apply {
            filters = arrayOf(InputFilter.LengthFilter(8))
            isSaveEnabled = false
        }

    private fun verifyPage(fields: LinearLayout, card: JSONObject) {
        screen.title(fields, "NFC card authentication", "Card scanned. Enter the employee PIN.")
        val pin = pinField(fields, "PIN thẻ")
        screen.primary("Xác thực") {
            val value = pin.text.toString()
            if (!value.matches(Regex("[0-9]{4,8}"))) {
                pin.error = "Nhập PIN gồm 4–8 chữ số."
                return@primary
            }
            val client = ApiClient(api.server)
            val payload = JSONObject().put("record", card.getString("record")).put("pin", value)
            action({
                val result = client.call("/kiosk/login", payload)
                client.token = result.getString("token")
                result.getString("name")
            }, discarded = { revoke(client) }) { employee ->
                api = client
                name = employee
                loadedAreas = false
                areas = emptyList()
                refreshing = false
                refreshFailed = false
                home()
                interacted()
                refresh()
            }
        }
    }

    private fun pinPage(fields: LinearLayout) {
        screen.title(fields, "Đổi PIN thẻ", name.orEmpty())
        val old = pinField(fields, "PIN hiện tại")
        val fresh = pinField(fields, "PIN mới")
        val confirm = pinField(fields, "Nhập lại PIN mới")
        screen.primary("Lưu PIN") {
            val before = old.text.toString()
            val after = fresh.text.toString()
            when {
                !before.matches(Regex("[0-9]{4,8}")) -> old.error = "Nhập PIN gồm 4–8 chữ số."
                !after.matches(Regex("[0-9]{4,8}")) -> fresh.error = "Nhập PIN gồm 4–8 chữ số."
                after == before -> fresh.error = "PIN mới phải khác PIN hiện tại."
                after != confirm.text.toString() -> confirm.error = "PIN xác nhận chưa khớp."
                else -> {
                    val data = JSONObject().put("oldPin", before).put("newPin", after)
                    action({ it.call("/kiosk/pin", data) }) { back(); screen.message("Đã đổi PIN thẻ.") }
                }
            }
        }
    }

    private fun clearCommandFeedback() {
        pendingCommand = null
        main.removeCallbacks(refreshCommand)
    }

    private fun showReceipt(command: PendingCommand, status: String?) {
        val device = command.deviceName
        val label = command.label
        if (status == "SENT") {
            screen.message("Đã gửi lệnh $label. Chờ $device xác nhận.")
            main.removeCallbacks(refreshCommand)
            main.postDelayed(refreshCommand, 1600)
            return
        }
        clearCommandFeedback()
        when (status) {
            "SUCCESS" -> screen.message("$device đã xác nhận lệnh $label.", transient = true)
            "FAILED", "REJECTED" -> screen.message("Lệnh $label trên $device thất bại.", true)
            "SUPERSEDED" -> screen.message("Lệnh $label trên $device đã được thay thế bởi lệnh mới.")
            else -> screen.message("Chưa xác minh được kết quả lệnh $label trên $device.", true)
        }
    }

    internal fun command(device: JSONObject, action: String, data: JSONObject = JSONObject()) {
        if (busy) return
        val targetArea = areaId ?: return
        clearCommandFeedback()
        val path = "/kiosk/devices/${device.getLong("id")}/command"
        val label = when (action) {
            "ON" -> "bật"
            "OFF" -> "tắt"
            "IRRIGATE" -> "tưới hẹn giờ"
            "AUTO" -> "cấu hình tưới tự động"
            else -> action
        }
        val payload = JSONObject(data.toString())
            .put("action", action)
            .put("requestId", java.util.UUID.randomUUID().toString())
        action({ it.call(path, payload) }) { receipt ->
            if (page in listOf(Page.TIMER, Page.AUTO)) back()
            val command = PendingCommand(receipt.getLong("id"), targetArea, device.getString("name"), label)
            pendingCommand = command
            showReceipt(command, receipt.getString("status"))
        }
    }

    private fun irrigationPage(fields: LinearLayout, device: JSONObject, auto: Boolean) {
        screen.title(fields, if (auto) "Cấu hình tưới tự động" else "Tưới hẹn giờ",
            area?.optString("name").orEmpty() + " · " + device.getString("name"))
        val enabled = CheckBox(this).apply { text = "Bật tưới tự động"; minHeight = ui.dp(48); setTextColor(ui.ink); isChecked = device.optBoolean("auto_enabled") }
        val threshold = if (auto) {
            ui.add(fields, enabled)
            ui.field(fields, "Ngưỡng độ ẩm đất (%)", device.optDouble("threshold", 30.0).toInt().toString(), numeric = true)
        } else null
        val seconds = ui.field(fields, "Thời gian tưới (giây)",
            if (auto) device.optInt("duration", 10).toString() else "10", numeric = true)
        screen.primary(if (auto) "Lưu cấu hình" else "Bắt đầu tưới") {
            val duration = seconds.text.toString().toIntOrNull()
            val limit = threshold?.text?.toString()?.toIntOrNull()
            when {
                duration == null || duration !in 1..300 -> seconds.error = "Nhập từ 1 đến 300 giây."
                threshold != null && (limit == null || limit !in 0..100) -> threshold.error = "Nhập từ 0 đến 100%."
                else -> {
                    val data = JSONObject().put("duration", duration)
                    if (auto) data.put("enabled", enabled.isChecked).put("threshold", limit)
                    command(device, if (auto) "AUTO" else "IRRIGATE", data)
                }
            }
        }
    }

}
