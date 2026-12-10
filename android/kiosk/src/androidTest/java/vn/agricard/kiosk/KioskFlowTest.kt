package vn.agricard.kiosk

import android.content.Intent
import android.text.method.PasswordTransformationMethod
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Emulator smoke tests. RF read/write needs a real phone and NTAG215. */
@RunWith(AndroidJUnit4::class)
class KioskFlowTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)

    @Test fun pinIsMaskedInNativeUi() {
        inst.runOnMainSync {
            val parent = LinearLayout(inst.targetContext)
            val input = KioskUi(parent.context).field(parent, "PIN", numeric = true, password = true)
            input.setText("123456")
            assertEquals("123456", input.text.toString())
            assertTrue(input.transformationMethod is PasswordTransformationMethod)
        }
    }

    @Test fun kioskOpensNfcEntryWithoutVirtualCardList() {
        val context = inst.targetContext
        context.startActivity(Intent(context, KioskActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("Quét thẻ NFC")), 15_000))
        assertFalse(device.hasObject(By.text("Kết nối thẻ ảo")))
    }

    @Test fun issuerOpensAdminLogin() {
        val context = inst.targetContext
        context.startActivity(Intent(context, ProvisionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("AgriCard | NFC issuer")), 15_000))
    }
}
