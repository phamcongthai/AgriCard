package vn.agricard.mobile

import android.content.Context
import android.content.Intent
import android.security.keystore.KeyInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey

/** Real Android Keystore, system BiometricPrompt and native UI over verified HTTPS. */
@RunWith(AndroidJUnit4::class)
class SecurityNativeTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=instrumentation.targetContext
    private val device=UiDevice.getInstance(instrumentation)
    private val api=ApiClient("https://127.0.0.1:8443")
    private fun text(label:String)=device.wait(Until.findObject(By.text(label)),20000) ?: error("Missing: $label")
    private fun button(label:String) {
        if(!device.hasObject(By.text(label))) UiScrollable(UiSelector().scrollable(true)).scrollIntoView(UiSelector().text(label))
        text(label).click()
    }
    private fun field(label:String,value:String) {
        if(!device.wait(Until.hasObject(By.desc(label)),5000)) UiScrollable(UiSelector().scrollable(true)).scrollIntoView(UiSelector().description(label))
        val input=device.wait(Until.findObject(By.desc(label)),15000) ?: error("Missing field: $label")
        input.click();input.text=value
    }
    @Test fun secureSettingsUsesAuthenticatedEncryption() {
        val settings=SecureSettings(context)
        settings.saveServer(api.server)
        val preferences=context.getSharedPreferences("secure-settings",Context.MODE_PRIVATE)
        val first=preferences.getString("server",null)!!
        assertFalse(first.contains("127.0.0.1"));assertEquals(api.server,settings.server())
        settings.saveServer(api.server)
        assertNotEquals(first,preferences.getString("server",null))
        val bytes=android.util.Base64.decode(first,android.util.Base64.NO_WRAP)
        bytes[bytes.size-1]=(bytes.last().toInt() xor 1).toByte()
        preferences.edit().putString("server",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)).commit()
        assertThrows(Exception::class.java) { settings.server() }
        settings.saveServer(api.server)
    }
    @Test fun nativeBiometricCommandRoundtrip() {
        val suffix=System.currentTimeMillis().toString().takeLast(8)
        val username="bio_$suffix";val password="Security@2026"
        api.token=api.call("/auth/login",JSONObject().put("username","admin").put("password","AgriAdmin@2026")).getString("token")
        api.call("/admin/users",JSONObject().put("username",username).put("password",password).put("fullName","Biometric Test"))
        val users=api.callArray("/admin/users")
        val uid=(0 until users.length()).map { users.getJSONObject(it) }.first { it.getString("username")==username }.getLong("id")
        // ApiClient intentionally exposes POST/GET only; use a direct PUT for fixture permission assignment.
        val connection=java.net.URL(api.server+"/api/admin/users/$uid").openConnection() as javax.net.ssl.HttpsURLConnection
        connection.requestMethod="PUT";connection.setRequestProperty("Authorization","Bearer "+api.token)
        connection.setRequestProperty("Content-Type","application/json");connection.doOutput=true
        connection.outputStream.use { it.write("{\"active\":true,\"groupId\":1}".toByteArray()) }
        assertEquals(200,connection.responseCode);connection.disconnect()
        SecureSettings(context).saveServer(api.server)
        device.executeShellCommand("pm grant vn.agricard.mobile android.permission.ACCESS_LOCAL_NETWORK")
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        text("Chào ngày mới.")
        field("Tên đăng nhập",username);field("Mật khẩu",password);device.pressBack();button("Đăng nhập")
        assertNotNull(text("Khu vực được cấp"))
        button("Tài khoản");button("Đăng ký sinh trắc học")
        device.wait(Until.findObject(By.desc("Mật khẩu xác nhận sinh trắc học")),10000)!!.text=password
        device.findObject(By.res("android:id/button1"))!!.click()
        println("WAIT_BIOMETRIC_ENROLL")
        assertNotNull(text("Đã đăng ký khóa sinh trắc học."))
        val alias="agricard-biometric-"+java.security.MessageDigest.getInstance("SHA-256").digest((api.server+"|"+uid).toByteArray()).joinToString("") { "%02x".format(it) }
        val keys=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey=keys.getKey(alias,null) as PrivateKey
        val info=KeyFactory.getInstance(privateKey.algorithm,"AndroidKeyStore").getKeySpec(privateKey,KeyInfo::class.java)
        assertTrue(info.isUserAuthenticationRequired)
        assertThrows(Exception::class.java) {
            java.security.Signature.getInstance("SHA256withECDSA").apply { initSign(privateKey);update("unauthenticated".toByteArray());sign() }
        }
        button("Trang chủ");button("Thông số và điều khiển")
        assertNotNull(text("Thông số, thiết bị và lịch sử trong khu vực được cấp."))
        device.takeScreenshot(File(context.getExternalFilesDir(null),"security-kotlin-area.png"))
        button("Bật thiết bị")
        println("WAIT_BIOMETRIC_COMMAND")
        assertTrue(device.wait(Until.hasObject(By.textStartsWith("Đã gửi lệnh #")),20000))
        button("Làm mới trạng thái")
        assertNotNull(text("Bơm tưới · Đang bật"))
        device.takeScreenshot(File(context.getExternalFilesDir(null),"security-kotlin-ack.png"))
        assertFalse(device.hasObject(By.clazz("android.webkit.WebView")))
        val receiver=context.packageManager.getReceiverInfo(android.content.ComponentName(context,FarmWidget::class.java),0)
        assertFalse(receiver.exported)
        instrumentation.runOnMainSync {
            val widget=FarmWidget().createViews(context,123).apply(context,null)
            assertEquals("Mở nông trại",widget.findViewById<android.widget.Button>(R.id.open_farm).text.toString())
            assertTrue(widget.findViewById<android.widget.Button>(R.id.open_farm).performClick())
        }
        // Widget opens an authentication screen; it never carries an actuator command.
        text("Chào ngày mới.")
    }
}
