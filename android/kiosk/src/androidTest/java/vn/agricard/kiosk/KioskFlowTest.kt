package vn.agricard.kiosk

import android.content.Intent
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import java.io.File
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import vn.agricard.mobile.ApiClient

@RunWith(AndroidJUnit4::class)
class KioskFlowTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(inst)
    private val args = InstrumentationRegistry.getArguments()
    private val timeout = 20_000L

    private fun tap(label: String) {
        val item = device.wait(Until.findObject(By.text(label)), timeout) ?: error("Missing: $label")
        item.click()
    }

    private fun tapBelow(label: String) {
        if (!device.hasObject(By.text(label))) {
            device.findObject(By.scrollable(true))?.scrollUntil(Direction.DOWN, Until.hasObject(By.text(label)))
        }
        tap(label)
    }

    private fun field(label: String, value: String) {
        val input = device.wait(Until.findObject(By.desc(label)), timeout) ?: error("Missing: $label")
        input.text = value
    }

    private fun capture(name: String) {
        if (args.getString("capture") != "true") return
        val output = File(inst.targetContext.getExternalFilesDir(null), "kiosk-$name.png")
        device.waitForIdle()
        assertTrue(device.takeScreenshot(output))
    }

    private fun expectPumpReceipt(action: String) {
        assertTrue("Missing pump confirmation for $action",
            device.wait(Until.hasObject(By.text("Bơm tưới đã xác nhận lệnh $action.")), timeout))
        assertFalse(device.hasObject(By.textContains("Chờ Bơm tưới xác nhận")))
    }

    private fun login(serial: String, pin: String) {
        tap("Kết nối thẻ ảo")
        val card = device.wait(Until.findObject(By.textEndsWith(serial)), timeout) ?: error("Missing test card")
        card.click()
        field("PIN thẻ", pin)
        tap("Xác thực")
        assertTrue(device.wait(Until.hasObject(By.text("Khu vực được cấp")), timeout))
    }

    @Test fun pinVisibilityIsIndependentAndPreservesInput() {
        inst.runOnMainSync {
            val parent = LinearLayout(inst.targetContext)
            val ui = KioskUi(parent.context)
            val input = ui.field(parent, "PIN hiện tại", numeric = true, password = true)
            val other = ui.field(parent, "PIN mới", numeric = true, password = true)
            input.setText("001234")
            other.setText("005678")
            input.setSelection(1, 4)

            fun displayed(field: EditText) =
                (field.transformationMethod?.getTransformation(field.text, field) ?: field.text).toString()
            fun assertMasked(field: EditText) {
                val text = displayed(field)
                assertEquals(field.length(), text.length)
                assertFalse("PIN digits must be masked on screen", text.any { it.isDigit() })
            }
            assertMasked(input)
            assertMasked(other)
            val matches = arrayListOf<View>()
            parent.findViewsWithText(matches, "Hiện PIN hiện tại", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            val toggle = matches.single()
            toggle.performClick()
            assertEquals("001234", displayed(input))
            assertEquals("Ẩn PIN hiện tại", toggle.contentDescription)
            assertMasked(other)
            assertEquals(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, input.inputType)
            assertEquals(1, input.selectionStart)
            assertEquals(4, input.selectionEnd)
            toggle.performClick()
            assertMasked(input)
            assertEquals("Hiện PIN hiện tại", toggle.contentDescription)
            assertEquals("001234", input.text.toString())
        }
    }

    @Test fun virtualCardWorkflow() {
        // tests/android_kiosk.py supplies a freshly provisioned card on its disposable stack.
        val server = requireNotNull(args.getString("fixtureServer"))
        val serial = requireNotNull(args.getString("fixtureCard"))
        val context = inst.targetContext
        val endpoint = context.dataDir.resolve("kiosk-server")
        val original = if (endpoint.exists()) endpoint.readBytes() else null
        endpoint.writeText(server)
        val intent = Intent(context, KioskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        var activity: KioskActivity? = null
        try {
            activity = inst.startActivitySync(intent) as KioskActivity
            assertTrue(device.wait(Until.hasObject(By.text("Nhà kính A")), timeout))
            assertFalse(device.hasObject(By.text("Máy chủ")))
            assertFalse(device.hasObject(By.text("Đổi PIN")))
            tap("Nhà kính A")
            assertTrue(device.wait(Until.hasObject(By.text("Cảm biến hiện tại")), timeout))
            assertFalse(device.hasObject(By.text("Lịch sử thao tác")))
            tap("Lịch sử cảm biến")
            tap("Nhiệt độ")
            tap("Độ ẩm đất")
            assertTrue(device.wait(Until.hasObject(By.text("Số đo gần nhất")), timeout))
            val chart = By.descStartsWith("Biểu đồ Độ ẩm đất")
            val readingsDeadline = SystemClock.elapsedRealtime() + timeout
            while (!device.hasObject(chart)) {
                assertTrue("Expected two soil measurements", SystemClock.elapsedRealtime() < readingsDeadline)
                SystemClock.sleep(1500)
                tapBelow("Làm mới")
            }
            device.findObject(By.scrollable(true))?.scroll(Direction.UP, 1f)
            capture("readings")
            device.pressBack()
            tap("Quay lại")
            login(serial, "001234")
            assertTrue(device.wait(Until.hasObject(By.text("Vườn rau B")), timeout))
            assertFalse(device.hasObject(By.text("Vườn cây C")))
            capture("areas")
            tap("Vườn rau B")
            tap("Lịch sử thao tác")
            assertTrue(device.wait(Until.hasObject(By.text("Vườn rau B")), timeout))
            assertTrue(device.wait(Until.hasObject(By.text("Chưa có thao tác.")), timeout))
            device.pressBack()
            device.findObject(By.scrollable(true))?.scroll(Direction.DOWN, 1f)
            assertFalse(device.hasObject(By.text("Tưới hẹn giờ")))
            tap("Quay lại")
            tap("Nhà kính A")
            assertTrue(device.wait(Until.hasObject(By.text("Lịch sử thao tác")), timeout))
            capture("area")
            device.wait(Until.findObject(By.desc("Bật Bơm tưới")), timeout).click()
            expectPumpReceipt("bật")
            assertTrue(device.hasObject(By.desc("Tắt Bơm tưới")))
            device.findObject(By.desc("Tắt Bơm tưới")).click()
            expectPumpReceipt("tắt")
            assertTrue(device.hasObject(By.desc("Bật Bơm tưới")))
            tapBelow("Cấu hình tưới tự động")
            field("Ngưỡng độ ẩm đất (%)", "33")
            field("Thời gian tưới (giây)", "7")
            SystemClock.sleep(8200)
            assertEquals("33", device.findObject(By.desc("Ngưỡng độ ẩm đất (%)")).text)
            tap("Lưu cấu hình")
            expectPumpReceipt("cấu hình tưới tự động")
            val probe = ApiClient(server)
            val deadline = SystemClock.elapsedRealtime() + timeout
            while (probe.callArray("/public/areas").getJSONObject(0).getJSONArray("devices")
                    .getJSONObject(0).getInt("threshold") != 33) {
                assertTrue("Pump did not acknowledge AUTO", SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(250)
            }
            device.findObject(By.scrollable(true))?.scroll(Direction.UP, 1f)
            tapBelow("Tưới hẹn giờ")
            field("Thời gian tưới (giây)", "2")
            tap("Bắt đầu tưới")
            expectPumpReceipt("tưới hẹn giờ")
            capture("command-confirmed")
            assertTrue("Pump should return to OFF after the timer",
                device.wait(Until.hasObject(By.desc("Bật Bơm tưới")), timeout))
            device.findObject(By.scrollable(true))?.scroll(Direction.UP, 1f)
            tap("Lịch sử thao tác")
            assertTrue(device.wait(Until.hasObject(By.text("Nhà kính A")), timeout))
            assertTrue(device.wait(Until.hasObject(By.text("Cấu hình tự động")), timeout))
            assertTrue(device.wait(Until.hasObject(By.text("Thành công")), timeout))
            capture("logs")
            tap("Quay lại")
            device.pressBack()
            tap("Đổi PIN")
            field("PIN hiện tại", "001234")
            field("PIN mới", "005678")
            field("Nhập lại PIN mới", "005678")
            tap("Lưu PIN")
            assertTrue(device.wait(Until.hasObject(By.text("Đã đổi PIN thẻ.")), timeout))
            tap("Hoàn tất")
            login(serial, "005678")
            // Public telemetry keeps polling during this wait; it must never renew the session.
            val warned = device.wait(Until.hasObject(By.text("Phiên sẽ kết thúc sau 15 giây.")), 130_000)
            assertTrue("Expected idle warning. Visible: " + device.findObjects(By.clazz("android.widget.TextView"))
                .take(12).joinToString { it.text.orEmpty() }, warned)
            assertTrue(device.wait(Until.hasObject(By.text("Hệ thống trang trại thông minh")), timeout))
            assertFalse(device.hasObject(By.text("Đổi PIN")))
        } finally {
            try {
                inst.runOnMainSync { activity?.finish() }
            } finally {
                if (original == null) endpoint.delete() else endpoint.writeBytes(original)
            }
        }
    }
}
