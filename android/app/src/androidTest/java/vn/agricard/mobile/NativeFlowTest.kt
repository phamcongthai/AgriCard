package vn.agricard.mobile

import android.content.ContentValues
import android.content.Intent
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File

/** Real native UI + real REST backend + Oracle applet. Run with adb reverse and Docker port 8181. */
@RunWith(AndroidJUnit4::class)
class NativeFlowTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private val api = ApiClient(InstrumentationRegistry.getArguments().getString("fixtureServer") ?: "http://127.0.0.1:8181")
    private val endpoint = context.dataDir.resolve("employee-server")
    private val originalEndpoint = if (endpoint.exists()) endpoint.readBytes() else null
    private val timeout = 15000L
    @get:Rule val captureFailure = object : TestWatcher() {
        override fun failed(error: Throwable, description: Description) { screenshot("native-failed") }
    }
    private fun text(value: String): UiObject2 = device.wait(Until.findObject(By.text(value)), timeout) ?: error("Missing native text: $value")
    private fun visible(value: String) = device.wait(Until.hasObject(By.text(value)), timeout)
    private fun scroll(label: String, description: Boolean = false) {
        val by = if(description) By.desc(label) else By.text(label)
        if(device.wait(Until.hasObject(by),1500))return
        val selector = if (description) UiSelector().description(label) else UiSelector().text(label)
        UiScrollable(UiSelector().scrollable(true)).setMaxSearchSwipes(12).scrollIntoView(selector)
    }
    private fun field(label: String, value: String) { scroll(label,true); val input=device.findObject(By.desc(label)) ?: error("Missing field $label"); input.click();input.text=value }
    private fun button(label: String) { if (!device.hasObject(By.text(label))) scroll(label); text(label).click() }
    private fun openAccount() {
        // Login can show the overview before its final refresh clears busy. Await navigation.
        repeat(10) {
            text("Tài khoản").click()
            if (device.wait(Until.hasObject(By.text("Tài khoản của tôi")), 1500)) return
        }
        error("Account navigation did not finish")
    }
    private fun screenshot(name: String) { device.takeScreenshot(File(context.getExternalFilesDir(null),"$name.png")) }
    private fun hideKeyboard() {
        inst.runOnMainSync {
            val imm=context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).forEach { imm.hideSoftInputFromWindow(it.window.decorView.windowToken,0) }
        }
        device.waitForIdle()
    }
    private fun login(user: String, password: String) { field("Tên đăng nhập",user);field("Mật khẩu",password);hideKeyboard();button("Đăng nhập") }
    private fun openSensors(areaName: String) {
        val label = "Xem cảm biến $areaName"
        // The bottom card can first appear as a thin strip behind the navigation bar.
        // Reveal the whole card before sending the tap.
        inst.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).single()
            val views = ArrayList<android.view.View>()
            activity.window.decorView.findViewsWithText(views, label, android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            val card = views.single { it.contentDescription == label }
            card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, card.height), true)
        }
        device.waitForIdle()
        device.wait(Until.findObject(By.desc(label)), timeout)!!.click()
        assertTrue("Could not open $areaName", visible("Cảm biến hiện tại"))
        assertTrue(visible("Nhiệt độ"))
        assertTrue(device.hasObject(By.text(areaName)))
    }

    private fun checkSensorAccess(username: String, password: String, group: JSONObject, grants: JSONArray) {
        val employee = ApiClient(api.server)
        employee.token = employee.call("/auth/login", JSONObject().put("username", username).put("password", password)).getString("token")
        val areas = employee.call("/employee/overview").getJSONArray("areas")
        assertEquals(3, areas.length())
        for (i in 0 until areas.length()) {
            val areaName = areas.getJSONObject(i).getString("name")
            openSensors(areaName)
            assertTrue(device.hasObject(By.text(java.util.regex.Pattern.compile("[0-9.,-]+ °C"))))
            for (label in listOf("Độ ẩm không khí", "Độ ẩm đất", "Ánh sáng")) {
                scroll(label)
                assertTrue(visible(label))
            }
            if (i < areas.length() - 1) device.pressBack()
        }
        // Remove the open area from this temporary group, then refresh the same session.
        val removed = areas.getJSONObject(2)
        val retained = JSONArray()
        for (i in 0 until grants.length()) {
            val grant = grants.getJSONObject(i)
            if (grant.getLong("areaId") != removed.getLong("id")) retained.put(grant)
        }
        api.call("/admin/groups", JSONObject(group.toString()).put("entries", retained))
        // Polling may have already taken us back to the area list.
        if (device.hasObject(By.text("Cảm biến hiện tại"))) button("Làm mới")
        assertTrue(visible("Khu vực này không còn trong danh sách được cấp."))
        assertFalse(device.hasObject(By.desc("Xem cảm biến " + removed.getString("name"))))
        assertEquals(2, employee.call("/employee/overview").getJSONArray("areas").length())

        val devices = areas.getJSONObject(0).getJSONArray("devices")
        for (i in 0 until devices.length()) {
            val deviceId = devices.getJSONObject(i).getLong("id")
            val result = runCatching { employee.call("/kiosk/devices/$deviceId/command", JSONObject().put("action", "ON")) }
            assertEquals(403, (result.exceptionOrNull() as? ApiFailure)?.status)
        }
    }
    private fun launchAt(url: String) {
        endpoint.writeText(url)
        inst.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(visible("Chào ngày mới."))
        assertTrue(visible("AgriCard"))
        assertFalse(device.hasObject(By.text("Máy chủ")))
    }
    @After fun restoreEndpoint() {
        if (originalEndpoint == null) endpoint.delete() else endpoint.writeBytes(originalEndpoint)
    }
    private fun pickPhoto() {
        button("Chọn ảnh")
        // Repeated runs may get "(1)" suffixes; never click DocumentsUI's Preview action.
        val picture=device.wait(Until.findObject(By.descStartsWith("AgriCard-native-test")),3000)
            ?: device.wait(Until.findObject(By.textStartsWith("AgriCard-native-test")),timeout)
        screenshot("native-picker")
        assertNotNull("Image filename must be present in Android document picker",picture)
        picture!!.click()
        assertTrue(visible("Đã chọn ảnh, sẵn sàng nạp thẻ."))
    }
    private fun fillRequest(cccd: String, mismatch: Boolean) {
        button("Yêu cầu cấp thẻ");pickPhoto()
        field("Họ và tên","Trần Minh Kotlin")
        scroll("Ngày sinh (yyyy-MM-dd)",true);device.findObject(By.desc("Ngày sinh (yyyy-MM-dd)"))!!.click()
        val ok=device.wait(Until.findObject(By.res("android:id/button1")),timeout)!!;ok.click()
        field("CCCD (12 chữ số)",cccd)
        field("PIN thẻ (4–8 chữ số)","123456");field("Nhập lại PIN",if(mismatch)"654321" else "123456")
        hideKeyboard();button("Gửi yêu cầu cấp thẻ")
        if(mismatch){assertTrue(visible("Hai mã PIN chưa trùng nhau."));field("Nhập lại PIN","123456");hideKeyboard();button("Gửi yêu cầu cấp thẻ")}
        assertTrue(visible("Chờ duyệt"))
    }
    @Test fun completeNativeEmployeeWorkflow() {
        val suffix=System.currentTimeMillis().toString().takeLast(8)
        val username="kt_$suffix";val password="Kotlin@2026";val cccd="9876$suffix"
        val admin=api.call("/auth/login",JSONObject().put("username","admin").put("password","AgriAdmin@2026"))
        api.token=admin.getString("token")
        api.call("/admin/users",JSONObject().put("username",username).put("password",password).put("fullName","Trần Minh Kotlin"))
        val values=ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,"AgriCard-native-test.jpg");put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg");put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/AgriCard");put(MediaStore.Images.Media.IS_PENDING,1) }
        val uri=context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values)!!
        context.contentResolver.openOutputStream(uri)!!.use { out -> inst.context.assets.open("portrait.jpg").use { it.copyTo(out) } }
        context.contentResolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
        device.executeShellCommand("pm grant vn.agricard.mobile android.permission.ACCESS_LOCAL_NETWORK")
        launchAt(api.server)
        login(username,"wrong-password");assertTrue(visible("Tài khoản hoặc mật khẩu không đúng."))
        login(username,password);assertTrue(visible("Bắt đầu hành trình xanh."))
        assertFalse(device.hasObject(By.text("Máy chủ")))
        assertFalse(device.hasObject(By.clazz("android.webkit.WebView")))
        button("Yêu cầu cấp thẻ");device.pressBack();assertTrue(visible("Bắt đầu hành trình xanh."))
        fillRequest(cccd,true)
        var requests=api.callArray("/admin/requests")
        var request=(0 until requests.length()).map{requests.getJSONObject(it)}.first{it.getString("username")==username}
        api.call("/admin/requests/${request.getLong("id")}/review",JSONObject().put("status","REVISION").put("note","Bổ sung hồ sơ kiểm thử Kotlin"))
        button("Làm mới");assertTrue(visible("Cần bổ sung"));assertTrue(visible("Bổ sung hồ sơ kiểm thử Kotlin"))
        fillRequest(cccd,false)
        requests=api.callArray("/admin/requests")
        request=(0 until requests.length()).map{requests.getJSONObject(it)}.first{it.getString("username")==username && it.getString("status")=="PENDING"}
        val areas = api.callArray("/admin/areas")
        val grants = JSONArray()
        for (i in 0..2) {
            val rights = if (i == 0) listOf("PUMP", "LIGHT") else listOf("VIEW")
            for (right in rights) grants.put(JSONObject().put("areaId", areas.getJSONObject(i).getLong("id")).put("action", right))
        }
        val group = JSONObject().put("name", "Cap quyen cam bien $suffix").put("entries", grants)
        group.put("id", api.call("/admin/groups", group).getLong("id"))
        val issued=api.call("/admin/requests/${request.getLong("id")}/issue",JSONObject().put("groupId",group.getLong("id")))
        button("Làm mới");assertTrue(visible("Sẵn sàng cho ngày mới."))
        checkSensorAccess(username, password, group, grants)
        text("Thẻ của tôi").click()
        assertTrue(visible(issued.getString("serial")));assertTrue(visible("Trần Minh Kotlin"))
        device.setOrientationLeft();scroll(issued.getString("serial"));assertTrue(visible(issued.getString("serial")))
        device.setOrientationNatural();assertTrue(visible(issued.getString("serial")))
        android.os.SystemClock.sleep(3500);screenshot("12-kotlin-card")
        val read=api.call("/admin/cards/${issued.getLong("id")}/read",JSONObject())
        assertTrue(read.getString("photo").startsWith("data:image/jpeg;base64,"));assertTrue(read.getString("profile").contains("Tran Minh Kotlin"))
        assertEquals(request.getString("photo"),read.getString("photo"))
        val crypto=api.call("/admin/cards/${issued.getLong("id")}/crypto",JSONObject())
        assertTrue(crypto.getBoolean("rsaVerified"));assertEquals(read.getString("profile"),crypto.getString("profile"))
        openAccount();field("Mật khẩu hiện tại","wrong-current");field("Mật khẩu mới","KotlinNew@2026");field("Nhập lại mật khẩu mới","KotlinNew@2026");hideKeyboard();button("Lưu mật khẩu")
        assertTrue(visible("Mật khẩu hiện tại không đúng."))
        field("Mật khẩu hiện tại",password);hideKeyboard();button("Lưu mật khẩu");assertTrue(visible("Đã đổi mật khẩu."))
        button("Đăng xuất");assertTrue(visible("Chào ngày mới."));login(username,password);assertTrue(visible("Tài khoản hoặc mật khẩu không đúng."))
        login(username,"KotlinNew@2026");assertTrue(visible("Sẵn sàng cho ngày mới."));openAccount();button("Đăng xuất")
        launchAt("http://127.0.0.1:9");login(username,"KotlinNew@2026");assertTrue(visible("Không kết nối được máy chủ. Vui lòng kiểm tra mạng và thử lại."));screenshot("13-kotlin-offline")
        launchAt(api.server);screenshot("14-kotlin-login")
    }
}
