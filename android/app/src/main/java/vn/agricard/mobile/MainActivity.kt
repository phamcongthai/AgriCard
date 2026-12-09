package vn.agricard.mobile

import android.app.Activity
import android.app.DatePickerDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var ui: NativeUi
    private lateinit var api: ApiClient
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var busy = false
    private var name = ""
    private var username = ""
    private var page = "home"
    private var overview: JSONObject? = null
    private var sensorAreaId = 0L
    private var pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var choosingWidget = false
    private var editingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var widgetGrant = ""
    private var homeScrollY = 0
    private var portrait = ""
    private var draftName = ""
    private var draftDob = ""
    private var draftCccd = ""
    private var nameInput: EditText? = null
    private var dobInput: EditText? = null
    private var cccdInput: EditText? = null
    private var photoPreview: ImageView? = null
    private val labels = mapOf("PENDING" to "Chờ duyệt", "REVISION" to "Cần bổ sung", "REJECTED" to "Từ chối", "ISSUED" to "Đã cấp", "PROVISIONING" to "Đang ghi thẻ", "FAILED" to "Thất bại", "ACTIVE" to "Hoạt động", "LOCKED" to "Đã khóa", "PIN_BLOCKED" to "PIN đã khóa", "REVOKED" to "Đã thu hồi")
    private val kioskActions = mapOf("PUMP" to "Điều khiển bơm", "LIGHT" to "Điều khiển đèn", "AUTO" to "Cấu hình tự động")
    private val poll = object : Runnable {
        override fun run() { if (api.token.isNotEmpty() && !busy && page in listOf("home", "card", "sensors")) refresh(quiet = true); handler.postDelayed(this, 15000) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = NativeUi(this)
        api = ApiClient(employeeServer(this))
        window.statusBarColor = ui.dark; window.navigationBarColor = Color.WHITE
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        renderLogin()
        acceptWidgetIntent(intent)
        localPermission()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { navigateBack() }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptWidgetIntent(intent)
    }
    private fun acceptWidgetIntent(intent: Intent) {
        if (intent.action !in listOf(SensorWidget.OPEN, SensorWidget.CHOOSE)) return
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (!SensorWidget.owns(this, id)) return
        pendingWidgetId = id
        choosingWidget = intent.action == SensorWidget.CHOOSE
        if (api.token.isNotEmpty()) refresh()
    }
    private fun widgetAccess() = SensorWidget.access(this)?.takeIf { it.grant == widgetGrant }
    private fun clearSession() {
        if (widgetAccess() != null) SensorWidget.signedOut(this)
        widgetGrant = ""
        api.token = ""
        overview = null
        portrait = ""
        page = "home"
        renderLogin()
    }
    override fun onResume() { super.onResume(); handler.postDelayed(poll, 15000) }
    override fun onPause() { handler.removeCallbacks(poll); super.onPause() }
    override fun onDestroy() { handler.removeCallbacksAndMessages(null); executor.shutdownNow(); super.onDestroy() }

    private fun localPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 37 && checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf("android.permission.ACCESS_LOCAL_NETWORK"), 72)
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 72 && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) message("Hãy cho phép AgriCard truy cập mạng nội bộ trong cài đặt ứng dụng.", true)
    }
    private fun frame(title: String, subtitle: String, navigation: Boolean = true) {
        root = ui.column().apply { setBackgroundColor(ui.background); fitsSystemWindows = true }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12)); setBackgroundColor(Color.WHITE) }
        header.addView(ui.text("AgriCard", 23f, ui.dark, true).apply {
            val logo = getDrawable(R.drawable.ic_leaf)?.apply { setBounds(0, 0, ui.dp(30), ui.dp(30)) }
            setCompoundDrawablesRelative(logo, null, null, null)
            compoundDrawablePadding = ui.dp(8)
            gravity = Gravity.CENTER_VERTICAL
        })
        root.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = ui.column().apply { setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(24)) }
        ui.add(content, ui.text("Hệ thống trang trại thông minh", 11f, ui.green, true), 8)
        ui.add(content, ui.text(title, 30f, ui.ink, true), 8)
        ui.add(content, ui.text(subtitle, 14f, ui.muted), 20)
        status = ui.text("", 14f); status.visibility = View.GONE; ui.add(content, status)
        scroll.addView(content); root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (navigation && api.token.isNotEmpty()) {
            val nav = LinearLayout(this).apply { setPadding(ui.dp(8), ui.dp(10), ui.dp(8), ui.dp(10)); setBackgroundColor(Color.WHITE) }
            for ((key, label) in listOf("home" to "Trang chủ", "card" to "Thẻ của tôi", "account" to "Tài khoản")) {
                nav.addView(ui.button(label, page != key) { if (!busy) { page = key; renderPage() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(3); marginEnd = ui.dp(3) })
            }
            root.addView(nav)
        }
        setContentView(root)
        root.post {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val appearance = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(appearance, appearance)
            } else {
                window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        }
    }
    private fun message(text: String, error: Boolean = false) {
        status.text = text; status.visibility = View.VISIBLE
        status.setTextColor(if (error) Color.rgb(166, 39, 39) else ui.green)
        if (error) (content.parent as? ScrollView)?.smoothScrollTo(0, 0)
    }
    private fun <T> task(work: () -> T, showProgress: Boolean = true, done: (T) -> Unit) {
        if (busy) return
        busy = true
        if (showProgress) message("Đang xử lý…")
        executor.execute {
            try { val value = work(); handler.post { if (!isDestroyed) {
                busy = false
                status.visibility = View.GONE
                done(value)
                if (!busy && pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && api.token.isNotEmpty()) refresh()
            } } }
            catch (e: Exception) { handler.post { if (!isDestroyed) {
                busy = false
                if (e is ApiFailure && api.token.isNotEmpty() && e.status in listOf(401, 403)) clearSession()
                message(if (e is ApiFailure || e is IllegalArgumentException) e.message.orEmpty() else "Không kết nối được máy chủ. Vui lòng kiểm tra mạng và thử lại.", true)
            } } }
        }
    }
    private fun renderLogin() {
        frame("Chào ngày mới.", "Đăng nhập để quản lý hồ sơ và thẻ nhân viên.", false)
        val panel = ui.panel(content)
        val user = ui.field(panel, "Tên đăng nhập", username)
        val password = ui.field(panel, "Mật khẩu", password = true)
        ui.add(panel, ui.button("Đăng nhập") {
            val u = user.text.toString().trim(); val p = password.text.toString()
            if (u.isEmpty() || p.isEmpty()) { message("Nhập tên đăng nhập và mật khẩu.", true); return@button }
            localPermission()
            task({
                val result = api.call("/auth/login", JSONObject().put("username", u).put("password", p).put("sensorWidget", true))
                if (result.optString("role") != "NV") throw ApiFailure(403, "App này dành cho nhân viên. Admin sử dụng giao diện web.")
                result
            }) { result ->
                username = u
                name = result.getString("name")
                api.token = result.getString("token")
                widgetGrant = result.optString("widgetAccess")
                SensorWidget.signedIn(this, api.server, result)
                password.text.clear()
                page = "home"
                refresh()
            }
        })
    }
    private fun refresh(quiet: Boolean = false) {
        val requestedPage = page
        task({ api.call("/employee/overview") }, showProgress = !quiet) { data ->
            val offset = (content.parent as ScrollView).scrollY
            val previous = overview
            overview = data
            val areas = data.getJSONArray("areas")
            val access = widgetAccess()
            if (access != null) SensorWidget.render(this, areas)
            if (pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val id = pendingWidgetId
                pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                if (SensorWidget.owns(this, id)) {
                    val selected = access?.let { SensorWidget.selectedArea(this, id, it) }
                    if (!choosingWidget && selected != null && (0 until areas.length()).any { areas.getJSONObject(it).getLong("id") == selected }) {
                        sensorAreaId = selected
                        page = "sensors"
                    } else {
                        editingWidgetId = id
                        page = "widget"
                    }
                    renderPage()
                    return@task
                }
            }
            // Sensor samples change frequently, but the home screen only displays area grants.
            if (quiet && page == "home" && requestedPage == page && previous != null &&
                previous.optJSONArray("requests")?.toString() == data.optJSONArray("requests")?.toString() &&
                previous.optJSONArray("cards")?.toString() == data.optJSONArray("cards")?.toString() &&
                areaGrants(previous) == areaGrants(data)) return@task
            renderPage()
            if (page == requestedPage && offset > 0) {
                val scroll = content.parent as ScrollView
                scroll.post { scroll.scrollTo(0, offset) }
            }
        }
    }
    private fun areaGrants(data: JSONObject): List<Triple<Long, String, String>> {
        val areas = data.getJSONArray("areas")
        return (0 until areas.length()).map { index ->
            val area = areas.getJSONObject(index)
            Triple(area.getLong("id"), area.getString("name"), area.optJSONArray("permissions")?.toString().orEmpty())
        }
    }
    private fun latest() = overview?.optJSONArray("requests")?.optJSONObject(0)
    private fun liveCard(): JSONObject? {
        val cards = overview?.optJSONArray("cards") ?: return null
        return (0 until cards.length()).map { cards.getJSONObject(it) }.firstOrNull { it.optString("status") in listOf("ACTIVE", "LOCKED", "PIN_BLOCKED") }
    }
    private fun canRequest() = liveCard() == null && latest()?.optString("status") !in listOf("PENDING", "PROVISIONING", "FAILED")
    private fun renderPage() {
        when (page) { "widget" -> renderWidgetAreas(); "sensors" -> renderSensors(); "card" -> renderCard(); "account" -> renderAccount(); "request" -> renderRequest(); else -> renderHome() }
    }
    private fun renderWidgetAreas() {
        frame("Chọn khu vực", "Widget sẽ hiển thị cảm biến của khu vực bạn chọn.", false)
        val areas = overview?.getJSONArray("areas") ?: JSONArray()
        val access = widgetAccess()
        if (access == null) message("Hãy đăng nhập lại để kết nối widget.", true)
        else if (areas.length() == 0) message("Bạn chưa được cấp khu vực để theo dõi.")
        else for (i in 0 until areas.length()) {
            val area = areas.getJSONObject(i)
            ui.add(content, ui.button(area.getString("name"), true) {
                if (!SensorWidget.owns(this, editingWidgetId) || widgetAccess() != access) return@button
                SensorWidget.bind(this, editingWidgetId, access, area.getLong("id"))
                SensorWidget.render(this, areas)
                page = "home"
                renderHome()
                moveTaskToBack(true)
            })
        }
        ui.add(content, ui.button("Quay lại", true) { navigateBack() })
    }
    private fun renderHome() {
        frame("Xin chào,\n${name.split(' ').takeLast(2).joinToString(" ")}", "Một kết nối nhỏ, cùng chăm sóc trang trại xanh.")
        val hero = ui.panel(content, true)
        val request = latest(); val card = liveCard()
        ui.add(hero, ui.text(if (card != null) "Sẵn sàng cho ngày mới." else if (request != null) labels[request.optString("status")] ?: "Đang xử lý" else "Bắt đầu hành trình xanh.", 23f, ui.dark, true))
        ui.add(hero, ui.text(if (card != null) "Thẻ đã được cấp. Xác thực tại kiosk để thao tác trong khu vực được phân quyền." else "Gửi hồ sơ và PIN bạn chọn để admin duyệt, nạp thẻ và cấp quyền.", 14f, ui.dark))
        if (canRequest()) ui.add(hero, ui.button("Yêu cầu cấp thẻ") { beginRequest() })
        if (card != null) ui.add(hero, ui.button("Xem thẻ của tôi") { page = "card"; renderCard() })
        if (request != null) {
            val panel = ui.panel(content)
            ui.add(panel, ui.text("Tiến trình cấp thẻ", 18f, ui.ink, true))
            ui.add(panel, ui.text(labels[request.optString("status")] ?: request.optString("status"), 16f, ui.green, true))
            ui.add(panel, ui.text("Gửi hồ sơ  →  Admin duyệt  →  Ghi thẻ  →  Hoàn tất", 13f, ui.muted))
            if (request.optString("note").isNotBlank()) ui.add(panel, ui.text(request.getString("note"), 14f))
        }
        ui.add(content, ui.text("Khu vực được cấp", 20f, ui.ink, true))
        val areas = overview?.optJSONArray("areas") ?: JSONArray()
        if (areas.length() == 0) ui.add(content, ui.text("Chưa được gán khu vực. Quyền sẽ có sau khi admin cấp thẻ.", 14f, ui.muted))
        for (i in 0 until areas.length()) {
            val area = areas.getJSONObject(i); val panel = ui.panel(content)
            val areaName = area.getString("name")
            val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            heading.addView(ui.text(areaName, 18f, ui.dark, true), LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(ui.text("›", 22f, ui.green))
            ui.add(panel, heading, 6)
            val permissions = area.optJSONArray("permissions") ?: JSONArray()
            val kioskRights = (0 until permissions.length()).mapNotNull { kioskActions[permissions.getJSONObject(it).optString("action")] }
            ui.add(panel, ui.text("Xem cảm biến", 14f, ui.green), if (kioskRights.isEmpty()) 0 else 4)
            if (kioskRights.isNotEmpty()) ui.add(panel, ui.text("Tại kiosk · " + kioskRights.joinToString(" · "), 13f, ui.muted), 0)
            panel.apply {
                isFocusable = true
                contentDescription = "Xem cảm biến $areaName"
                val ripple = TypedValue()
                if (theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true))
                    foreground = getDrawable(ripple.resourceId)
                setOnClickListener {
                    homeScrollY = (content.parent as ScrollView).scrollY
                    sensorAreaId = area.getLong("id")
                    page = "sensors"
                    // Wait for a fresh permission-filtered overview before showing measurements.
                    sensorFrame(areaName)
                    refresh()
                }
            }
        }
        ui.add(content, ui.button("Làm mới", true) { refresh() })
    }
    private fun sensorFrame(areaName: String) {
        frame(areaName, "Cảm biến hiện tại", false)
        val navigation = LinearLayout(this).apply {
            addView(ui.button("Quay lại", true) { navigateBack() })
            addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(ui.button("Làm mới", true) { refresh() })
        }
        ui.add(content, navigation, 14)
    }
    private fun renderSensors() {
        val areas = overview?.optJSONArray("areas") ?: JSONArray()
        val area = (0 until areas.length()).map { areas.getJSONObject(it) }.find { it.getLong("id") == sensorAreaId }
        if (area == null) {
            page = "home"
            renderHome()
            message("Khu vực này không còn trong danh sách được cấp.")
            return
        }
        sensorFrame(area.getString("name"))
        ui.addSensorReadings(content, area.optJSONArray("readings") ?: JSONArray())
        widgetAccess()?.let { access ->
            ui.add(content, ui.button("Ghim widget lên màn hình chính", true) {
                if (!SensorWidget.pin(this, sensorAreaId, access))
                    message("Nhấn giữ màn hình chính, mở Tiện ích và chọn Cảm biến AgriCard.")
            })
        }
    }
    private fun renderCard() {
        frame("Thẻ của tôi", "Danh tính của bạn trong trang trại.")
        val cards = overview?.optJSONArray("cards") ?: JSONArray()
        if (cards.length() == 0) { ui.add(content, ui.text("Bạn chưa được cấp thẻ.")); if (canRequest()) ui.add(content, ui.button("Yêu cầu cấp thẻ") { beginRequest() }) }
        for (i in 0 until cards.length()) {
            val card = cards.getJSONObject(i); val panel = ui.panel(content, true)
            val image = ImageView(this).apply { contentDescription = "Ảnh nhân viên trên thẻ"; scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(Portrait.decode(card.optString("photo"))) }
            panel.addView(image, LinearLayout.LayoutParams(ui.dp(96), ui.dp(120)).apply { bottomMargin = ui.dp(16) })
            ui.add(panel, ui.text(name, 24f, ui.dark, true))
            ui.add(panel, ui.text(card.optString("serial"), 15f, ui.dark))
            ui.add(panel, ui.text(labels[card.optString("status")] ?: card.optString("status"), 15f, ui.green, true))
            ui.add(panel, ui.text("PIN không hiển thị trong app. Đổi PIN tại kiosk bằng PIN hiện tại.", 13f, ui.muted))
        }
        ui.add(content, ui.button("Làm mới", true) { refresh() })
    }
    private fun beginRequest() {
        if (busy) return
        val r = latest(); draftName = r?.optString("full_name") ?: name; draftDob = r?.optString("dob").orEmpty(); draftCccd = r?.optString("cccd").orEmpty()
        portrait = ""; page = "request"; renderRequest()
    }
    private fun renderRequest() {
        frame("Yêu cầu cấp thẻ", "Hồ sơ sẽ được admin kiểm tra trước khi cấp thẻ.", false)
        val panel = ui.panel(content)
        photoPreview = ImageView(this).apply { contentDescription = "Ảnh chân dung đã chọn"; scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(Portrait.decode(portrait)); setBackgroundColor(Color.rgb(232,243,233)) }
        panel.addView(photoPreview, LinearLayout.LayoutParams(ui.dp(96), ui.dp(120)).apply { bottomMargin = ui.dp(12) })
        ui.add(panel, ui.button("Chọn ảnh", true) {
            if (!busy) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }, 71)
        })
        ui.add(panel, ui.text("Ảnh tự cắt 160 × 200, nén JPEG dưới 12 KB để lưu trực tiếp trên thẻ.", 12f, ui.muted))
        nameInput = ui.field(panel, "Họ và tên", draftName)
        dobInput = ui.field(panel, "Ngày sinh (yyyy-MM-dd)", draftDob).apply {
            isFocusable = false; setOnClickListener {
                val dialog = DatePickerDialog(this@MainActivity, { _, year, month, day -> setText("%04d-%02d-%02d".format(year,month+1,day)) }, 2000,0,15)
                dialog.datePicker.maxDate = System.currentTimeMillis(); dialog.show()
            }
        }
        cccdInput = ui.field(panel, "CCCD (12 chữ số)", draftCccd, numeric = true)
        val pin = ui.field(panel, "PIN thẻ (4–8 chữ số)", password = true, numeric = true)
        val confirm = ui.field(panel, "Nhập lại PIN", password = true, numeric = true)
        ui.add(panel, ui.text("Đây là PIN chính thức của thẻ do bạn tự chọn. Admin không xem được PIN.", 13f, ui.muted))
        ui.add(panel, ui.button("Gửi yêu cầu cấp thẻ") {
            val n = nameInput!!.text.toString().trim(); val dob = dobInput!!.text.toString(); val cccd = cccdInput!!.text.toString(); val p = pin.text.toString()
            val error = when {
                portrait.isBlank() -> "Vui lòng chọn ảnh chân dung."
                n.isBlank() || n.length > 80 -> "Họ tên cần từ 1 đến 80 ký tự."
                dob.isBlank() -> "Vui lòng chọn ngày sinh."
                !cccd.matches(Regex("[0-9]{12}")) -> "CCCD phải có đúng 12 chữ số."
                !p.matches(Regex("[0-9]{4,8}")) -> "PIN gồm 4 đến 8 chữ số."
                p != confirm.text.toString() -> "Hai mã PIN chưa trùng nhau."
                else -> null
            }
            if (error != null) { message(error,true); return@button }
            task({ api.call("/employee/requests", JSONObject().put("fullName",n).put("dob",dob).put("cccd",cccd).put("photo",portrait).put("pin",p)) }) {
                pin.text.clear(); confirm.text.clear(); portrait = ""; name = n; page = "home"
                Toast.makeText(this,"Đã gửi yêu cầu cấp thẻ.",Toast.LENGTH_LONG).show(); refresh()
            }
        })
        ui.add(content, ui.button("Quay lại", true) { if (!busy) { portrait = ""; page = "home"; renderHome() } })
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode == 71 && resultCode == RESULT_OK && data?.data != null) {
            draftName = nameInput?.text.toString(); draftDob = dobInput?.text.toString(); draftCccd = cccdInput?.text.toString()
            task({ Portrait.fromUri(this,data.data!!) }) { portrait = it; photoPreview?.setImageBitmap(Portrait.decode(it)); message("Đã chọn ảnh, sẵn sàng nạp thẻ.") }
        }
    }
    private fun renderAccount() {
        frame("Tài khoản của tôi", "Quản lý đăng nhập ứng dụng.")
        val panel = ui.panel(content)
        ui.add(panel, ui.text(name,22f,ui.dark,true)); ui.add(panel,ui.text("@$username · Nhân viên",14f,ui.muted))
        val old = ui.field(panel,"Mật khẩu hiện tại",password=true)
        val fresh = ui.field(panel,"Mật khẩu mới",password=true)
        val confirm = ui.field(panel,"Nhập lại mật khẩu mới",password=true)
        ui.add(panel,ui.button("Lưu mật khẩu") {
            val n = fresh.text.toString()
            if (n.length < 8 || n.length > 100 || n != confirm.text.toString()) { message("Mật khẩu mới cần 8–100 ký tự và nhập lại trùng khớp.",true); return@button }
            task({ api.call("/me/password",JSONObject().put("oldPassword",old.text.toString()).put("newPassword",n)) }) { old.text.clear();fresh.text.clear();confirm.text.clear();message("Đã đổi mật khẩu.") }
        })
        ui.add(content,ui.button("Đăng xuất",true) {
            if (!busy) {
                val session = ApiClient(api.server).also { it.token = api.token }
                pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                clearSession()
                executor.execute { runCatching { session.call("/auth/logout", JSONObject()) } }
            }
        })
    }
    @Deprecated("Native back navigation")
    override fun onBackPressed() { navigateBack() }
    private fun navigateBack() {
        if (page == "sensors" && api.token.isNotEmpty()) {
            page = "home"
            renderHome()
            val scroll = content.parent as ScrollView
            scroll.post { scroll.scrollTo(0, homeScrollY) }
            return
        }
        if (busy) return
        if (api.token.isNotEmpty() && page!="home") { page="home";portrait="";renderHome() } else finish()
    }
}
