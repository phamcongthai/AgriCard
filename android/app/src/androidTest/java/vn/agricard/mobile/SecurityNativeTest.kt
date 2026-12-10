package vn.agricard.mobile

import android.content.Intent
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Android Keystore and launch tests without any local server dependency. */
@RunWith(AndroidJUnit4::class)
class SecurityNativeTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext

    @Test fun secureSettingsUsesAuthenticatedEncryption() {
        val settings = SecureSettings(context)
        val url = "https://api.example.invalid"
        settings.saveServer(url)
        val prefs = context.getSharedPreferences("secure-settings", 0)
        val first = prefs.getString("server", null)!!
        assertFalse(first.contains(url))
        assertEquals(url, settings.server())
        settings.saveServer(url)
        assertNotEquals(first, prefs.getString("server", null))
        val bytes = Base64.decode(first, Base64.NO_WRAP)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        prefs.edit().putString("server", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        assertThrows(Exception::class.java) { settings.server() }
        settings.saveServer(url)
    }

    @Test fun employeeAppOpensNativeLogin() {
        val device = UiDevice.getInstance(inst)
        device.executeShellCommand("pm grant vn.agricard.mobile android.permission.ACCESS_LOCAL_NETWORK")
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("Đăng nhập")), 15_000))
    }
}
