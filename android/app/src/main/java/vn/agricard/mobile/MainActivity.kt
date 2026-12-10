package vn.agricard.mobile

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var settings: SecureSettings
    private var userId = 0L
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
    private var portrait = ""
    private var draftName = ""
    private var draftDob = ""
    private var draftCccd = ""
    private var nameInput: EditText? = null
    private var dobInput: EditText? = null
    private var cccdInput: EditText? = null
    private var photoPreview: ImageView? = null
    private val labels = mapOf("PENDING" to "Chờ duyệt", "REVISION" to "Cần bổ sung", "REJECTED" to "Từ chối", "ISSUED" to "Đã cấp", "PROVISIONING" to "Đang ghi thẻ", "FAILED" to "Thất bại", "ACTIVE" to "Hoạt động", "LOCKED" to "Đã khóa", "PIN_BLOCKED" to "PIN đã khóa", "REVOKED" to "Đã thu hồi")
    private val actions = mapOf("VIEW" to "Xem khu vực", "PUMP" to "Điều khiển bơm", "LIGHT" to "Điều khiển đèn", "AUTO" to "Cấu hình tự động")
    private val poll = object : Runnable {
        override fun run() { if (api.token.isNotEmpty() && !busy && page in listOf("home", "card")) refresh(); handler.postDelayed(this, 15000) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = NativeUi(this)
        settings = SecureSettings(this)
        var damagedSettings=false
        val savedServer=try { settings.server() } catch (_: Exception) { damagedSettings=true;null }
        api = ApiClient(if(damagedSettings) "" else savedServer ?: if (BuildConfig.DEBUG) "http://10.0.2.2:8180" else BuildConfig.API_BASE_URL)
        getPreferences(0).edit().remove("server").apply()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.statusBarColor = ui.dark; window.navigationBarColor = Color.WHITE
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        renderLogin()
        if(damagedSettings) message("Cấu hình lưu trữ bị lỗi hoặc bị sửa. Hãy đặt lại Máy chủ trước khi đăng nhập.",true)
        localPermission()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { navigateBack() }
        }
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
        if (requestCode == 72 && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) message("Cần cho phép mạng nội bộ để kết nối máy chủ. Bấm Máy chủ để thử lại.", true)
    }
    private fun frame(title: String, subtitle: String, navigation: Boolean = true) {
        // Permit screenshots of public sensor/control views for the report, protect identity/credentials.
        if(page=="area") window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root = ui.column().apply { setBackgroundColor(ui.background); fitsSystemWindows = true }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12)); setBackgroundColor(Color.WHITE) }
        header.addView(ui.text("❧  AgriCard", 23f, ui.dark, true), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(ui.button("Máy chủ", true) { configure() })
        root.addView(header)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = ui.column().apply { setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(24)) }
        ui.add(content, ui.text("AN NHIÊN FARM", 11f, ui.green, true), 8)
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
    private fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true; message("Đang xử lý…")
        executor.execute {
            try { val value = work(); handler.post { if (!isDestroyed) { busy = false; status.visibility = View.GONE; done(value) } } }
            catch (e: Exception) { handler.post { if (!isDestroyed) {
                busy = false
                if (e is ApiFailure && e.status == 401 && api.token.isNotEmpty()) { api.token = ""; overview = null; page = "home"; renderLogin() }
                message(if (e is ApiFailure || e is IllegalArgumentException) e.message.orEmpty() else "Không kết nối được máy chủ. Kiểm tra mạng và địa chỉ trong Máy chủ.", true)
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
                val result = api.call("/auth/login", JSONObject().put("username", u).put("password", p))
                if (result.optString("role") != "NV") throw ApiFailure(403, "App này dành cho nhân viên. Admin sử dụng giao diện web.")
                result
            }) { result -> username = u; name = result.getString("name"); api.token = result.getString("token"); password.text.clear(); page = "home"; refresh() }
        })
        ui.add(content, ui.text("Mật khẩu dùng cho app. PIN dùng xác thực thẻ tại kiosk.", 13f, ui.muted))
    }
    private fun refresh() { task({
        userId = api.call("/me").getLong("id")
        api.call("/employee/overview")
    }) { overview = it; renderPage() } }
    private fun latest() = overview?.optJSONArray("requests")?.optJSONObject(0)
    private fun liveCard(): JSONObject? {
        val cards = overview?.optJSONArray("cards") ?: return null
        return (0 until cards.length()).map { cards.getJSONObject(it) }.firstOrNull { it.optString("status") in listOf("ACTIVE", "LOCKED", "PIN_BLOCKED") }
    }
    private fun canRequest() = liveCard() == null && latest()?.optString("status") !in listOf("PENDING", "PROVISIONING", "FAILED")
    private fun renderPage() {
        when (page) { "card" -> renderCard(); "account" -> renderAccount(); "request" -> renderRequest(); else -> renderHome() }
    }
    private fun renderHome() {
        frame("Xin chào,\n${name.split(' ').takeLast(2).joinToString(" ")}", "Một kết nối nhỏ, cùng chăm sóc nông trại xanh.")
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
            ui.add(panel, ui.text(area.getString("name"), 18f, ui.dark, true))
            val permissions = area.optJSONArray("permissions") ?: JSONArray()
            ui.add(panel, ui.text((0 until permissions.length()).joinToString(" · ") { actions[permissions.getJSONObject(it).optString("action")] ?: "Xem khu vực" }, 13f, ui.muted))
            ui.add(panel, ui.button("Thông số và điều khiển", true) { showArea(area) })
        }
        ui.add(content, ui.button("Làm mới", true) { refresh() })
    }
    private fun renderCard() {
        frame("Thẻ của tôi", "Danh tính của bạn trong nông trại.")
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
        ui.add(panel,ui.text("Bảo mật thao tác",20f,ui.dark,true))
        ui.add(panel,ui.text("Đăng ký khóa sinh trắc học cho tài khoản và máy chủ này. Đổi vân tay cần đăng ký lại.",13f,ui.muted))
        ui.add(panel,ui.button("Đăng ký sinh trắc học",true) { enrollBiometric() })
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
            if (!busy) task({ api.call("/auth/logout",JSONObject()) }) { api.token="";overview=null;portrait="";page="home";renderLogin() }
        })
    }
    private fun biometricSigner(): BiometricSigner {
        val scope = java.security.MessageDigest.getInstance("SHA-256")
            .digest((api.server + "|" + userId).toByteArray()).joinToString("") { "%02x".format(it) }
        return BiometricSigner(this,"agricard-biometric-$scope")
    }
    private fun enrollBiometric() {
        val password=EditText(this).apply { inputType=129; hint="Mật khẩu tài khoản"; contentDescription="Mật khẩu xác nhận sinh trắc học" }
        AlertDialog.Builder(this).setTitle("Đăng ký / thay khóa sinh trắc học")
            .setMessage("Xác nhận mật khẩu và sinh trắc học. Khóa cũ trên máy chủ sẽ được thay thế.")
            .setView(password).setNegativeButton("Hủy",null).setPositiveButton("Xác nhận") { _,_ ->
                val secret=password.text.toString(); password.text.clear()
                try {
                    val signer=biometricSigner(); signer.reset()
                    val publicKey=signer.publicKey()
                    signer.sign("AGRICARD-ENROLL-1|$userId") { signature,error ->
                        if(signature==null) message(error.orEmpty(),true)
                        else task({ api.call("/security/enroll",JSONObject().put("password",secret)
                            .put("publicKey",publicKey).put("signature",signature)) }) { message("Đã đăng ký khóa sinh trắc học.") }
                    }
                } catch (_: Exception) { message("Cần thiết lập vân tay/sinh trắc học mạnh và khóa màn hình trước.",true) }
            }.show()
    }
    private fun showArea(area: JSONObject) {
        page="area"
        frame(area.getString("name"),"Thông số, thiết bị và lịch sử trong khu vực được cấp.")
        val readings=area.optJSONArray("readings") ?: JSONArray()
        for(i in 0 until readings.length()) {
            val r=readings.getJSONObject(i)
            ui.add(content,ui.text("${r.optString("type")}: ${r.opt("value")} ${r.optString("unit")}",16f))
        }
        val permissions=area.optJSONArray("permissions") ?: JSONArray()
        val allowed=(0 until permissions.length()).map { permissions.getJSONObject(it).getString("action") }
        val devices=area.optJSONArray("devices") ?: JSONArray()
        for(i in 0 until devices.length()) {
            val d=devices.getJSONObject(i); val panel=ui.panel(content)
            ui.add(panel,ui.text("${d.getString("name")} · ${if(d.optBoolean("state")) "Đang bật" else "Đang tắt"}",18f,ui.dark,true))
            ui.add(panel,ui.text(if(d.optBoolean("online")) "Trực tuyến" else "Mất kết nối",13f,ui.muted))
            if(d.getString("type") in allowed) {
                for(action in listOf("ON","OFF")) ui.add(panel,ui.button(if(action=="ON") "Bật thiết bị" else "Tắt thiết bị",true) {
                    secureCommand(d.getLong("id"),JSONObject().put("action",action))
                })
                if(d.getString("type")=="PUMP") {
                    val seconds=ui.field(panel,"Tưới hẹn giờ (giây)","10",numeric=true)
                    ui.add(panel,ui.button("Tưới hẹn giờ",true) {
                        val duration=seconds.text.toString().toIntOrNull()
                        if(duration==null || duration !in 1..300) message("Thời gian tưới cần 1–300 giây.",true)
                        else secureCommand(d.getLong("id"),JSONObject().put("action","IRRIGATE").put("duration",duration))
                    })
                }
            }
            if(d.getString("type")=="PUMP" && "AUTO" in allowed) {
                val threshold=ui.field(panel,"Ngưỡng độ ẩm (%)",d.optString("threshold","30"))
                val duration=ui.field(panel,"Thời gian tưới (giây)",d.optString("duration","10"),numeric=true)
                ui.add(panel,ui.button("Bật / lưu tự động",true) {
                    val t=threshold.text.toString().toDoubleOrNull();val seconds=duration.text.toString().toIntOrNull()
                    if(t==null || !t.isFinite() || t !in 0.0..100.0 || seconds==null || seconds !in 1..300) message("Ngưỡng 0–100, thời gian 1–300 giây.",true)
                    else secureCommand(d.getLong("id"),JSONObject().put("action","AUTO").put("threshold",t).put("duration",seconds).put("enabled",true))
                })
                ui.add(panel,ui.button("Tắt tự động",true) { secureCommand(d.getLong("id"),JSONObject().put("action","AUTO").put("enabled",false)) })
            }
        }
        ui.add(content,ui.button("Làm mới trạng thái",true) {
            task({ api.call("/employee/overview") }) { data ->
                overview=data
                val list=data.getJSONArray("areas")
                (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.getLong("id")==area.getLong("id") }?.let { showArea(it) }
            }
        })
        ui.add(content,ui.button("Xem lịch sử",true) {
            task({ api.callArray("/employee/logs/${area.getLong("id")}") }) { logs ->
                AlertDialog.Builder(this).setTitle("Lịch sử khu vực").setMessage((0 until minOf(20,logs.length())).joinToString("\n") {
                    val l=logs.getJSONObject(it);"${l.optString("action")} · ${l.optString("status")} · ${l.optString("created_at")}" }.ifBlank { "Chưa có thao tác" }).setPositiveButton("Đóng",null).show()
            }
        })
    }
    private fun secureCommand(device: Long, command: JSONObject) {
        if(!BuildConfig.DEBUG && (android.os.Debug.isDebuggerConnected() || listOf("/system/xbin/su","/system/bin/su","/sbin/su").any { java.io.File(it).exists() })) {
            message("Môi trường có dấu hiệu root/debug. Điều khiển bị chặn trong bản release.",true);return
        }
        command.put("deviceId",device).put("requestId",java.util.UUID.randomUUID().toString())
        task({ api.call("/security/challenge",command) }) { challenge ->
            biometricSigner().sign(challenge.getString("payload")) { signature,error ->
                if(signature==null) message(error.orEmpty(),true)
                else {
                    command.put("challengeId",challenge.getString("challengeId")).put("signature",signature)
                    task({ api.call("/employee/devices/$device/command",command) }) {
                        message("Đã gửi lệnh #${it.getLong("id")}. Làm mới để xem phản hồi thiết bị.")
                    }
                }
            }
        }
    }
    private fun configure() {
        if (busy) return
        val input = EditText(this).apply { setText(api.server); setSingleLine(true); contentDescription="Địa chỉ máy chủ" }
        val dialog=AlertDialog.Builder(this).setTitle("Máy chủ AgriCard").setMessage("Emulator: http://10.0.2.2:8180\nUSB: http://127.0.0.1:8180\nDocker: dùng cổng WEB_PORT đã cấu hình.").setView(input).setNegativeButton("Hủy",null).setPositiveButton("Kết nối",null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val server=input.text.toString().trim().trimEnd('/');val uri=Uri.parse(server)
            if (uri.scheme !in listOf("http","https") || uri.host.isNullOrEmpty() || uri.userInfo!=null || (!uri.path.isNullOrEmpty() && uri.path!="/")) { input.error="Địa chỉ phải là http(s)://máy-chủ:cổng";return@setOnClickListener }
            if (!BuildConfig.DEBUG && uri.scheme != "https") { input.error="Bản release bắt buộc HTTPS";return@setOnClickListener }
            settings.saveServer(server)
            api.server=server;api.token="";overview=null;portrait="";page="home";dialog.dismiss();renderLogin();localPermission();message("Đã lưu máy chủ. Vui lòng đăng nhập lại.")
        } };dialog.show()
    }
    @Deprecated("Native back navigation")
    override fun onBackPressed() { navigateBack() }
    private fun navigateBack() {
        if (busy) return
        if (api.token.isNotEmpty() && page!="home") { page="home";portrait="";renderHome() } else finish()
    }
}
