package vn.agricard.kiosk

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import vn.agricard.mobile.ApiClient
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Admin-only issuer on the NFC phone. The web approves; this Activity writes and reads back. */
class ProvisionActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val readerBusy = AtomicBoolean(false)
    private val adapter by lazy { NfcAdapter.getDefaultAdapter(this) }
    private lateinit var api: ApiClient
    private lateinit var server: EditText
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var status: TextView
    private lateinit var cards: LinearLayout
    @Volatile private var cardId: Long? = null
    @Volatile private var record: String? = null
    @Volatile private var writtenUid: String? = null
    @Volatile private var inspectMode = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        api = ApiClient(getSharedPreferences("agricard", 0).getString("server", null)
            ?: BuildConfig.API_BASE_URL)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        root.addView(TextView(this).apply { text = "AgriCard | NFC issuer"; textSize = 23f })
        server = field(root, "Backend HTTPS URL", api.server)
        username = field(root, "Admin username", "admin")
        password = field(root, "Admin password", "").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        button(root, "Admin login") { login() }
        status = TextView(this).apply { text = "Log in to provision an NTAG215 card."; textSize = 16f }
        root.addView(status)
        button(root, "Inspect a physical card") {
            if (api.token.isBlank()) { message("Admin login required."); return@button }
            inspectMode = true
            cardId = null
            record = null
            message("Tap the physical NFC card to inspect it.")
        }
        cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(cards)
        if (adapter == null) message("This phone has no NFC hardware.")
    }

    override fun onResume() {
        super.onResume()
        adapter?.enableReaderMode(this, { tag -> scan(tag) }, NfcAdapter.FLAG_READER_NFC_A, null)
    }

    override fun onPause() {
        adapter?.disableReaderMode(this)
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun field(parent: LinearLayout, hint: String, value: String): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine(true)
            parent.addView(this, ViewGroup.LayoutParams(-1, -2))
        }

    private fun button(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply { text = label; setOnClickListener { action() } })
    }

    private fun message(value: String) = main.post { status.text = value }

    private fun login() {
        val url = server.text.toString().trim().trimEnd('/')
        if (!url.startsWith("https://") && !(BuildConfig.DEBUG && url.startsWith("http://"))) {
            message("The deployed app requires HTTPS.")
            return
        }
        api = ApiClient(url)
        val user = username.text.toString()
        val pass = password.text.toString()
        password.text.clear()
        io.execute {
            runCatching {
                val response = api.call("/auth/login", JSONObject()
                    .put("username", user).put("password", pass))
                require(response.optString("role") == "ADMIN") { "Admin role required." }
                api.token = response.getString("token")
                getSharedPreferences("agricard", 0).edit().putString("server", url).apply()
                loadPending()
            }.onFailure { message(it.message ?: "Login failed.") }
        }
    }

    private fun loadPending() {
        val result = runCatching { api.callArray("/admin/nfc/pending") }
        result.onFailure { message(it.message ?: "Cannot load pending cards.") }
        result.onSuccess { array -> main.post {
            cards.removeAllViews()
            message("Pending cards: ${array.length()}")
            for (i in 0 until array.length()) {
                val card = array.getJSONObject(i)
                button(cards, "Write ${card.getString("full_name")} | ${card.getString("serial")}") {
                    begin(card.getLong("id"))
                }
            }
        } }
    }

    private fun begin(id: Long) {
        io.execute {
            runCatching { api.call("/admin/nfc/$id/begin", JSONObject()) }
                .onSuccess {
                    cardId = id
                    record = it.getString("record")
                    writtenUid = null
                    inspectMode = false
                    message("Tap a blank NTAG215 card to write. Keep this screen open.")
                }.onFailure { message(it.message ?: "Cannot begin issuance.") }
        }
    }

    private fun scan(tag: Tag) {
        if (!readerBusy.compareAndSet(false, true)) return
        io.execute {
            try {
                val current = record
                val uid = NfcRecords.uid(tag)
                when {
                    inspectMode -> {
                        val read = NfcRecords.read(tag)
                        val result = api.call("/admin/nfc/inspect", JSONObject().put("record", read))
                        inspectMode = false
                        message("${result.getString("fullName")} | ${result.getString("serial")} | ${result.getString("status")} | DOB ${result.getString("dob")} | CCCD ${result.getString("cccd")}")
                    }
                    current != null && writtenUid == null -> {
                        NfcRecords.write(tag, current)
                        writtenUid = uid
                        message("Written. Remove the card and tap it again to verify.")
                    }
                    current != null && writtenUid == uid -> {
                        require(NfcRecords.read(tag) == current) { "Read-back differs from issued record." }
                        api.call("/admin/nfc/${cardId ?: error("Missing card ID")}/complete",
                            JSONObject().put("uid", uid).put("record", current))
                        record = null
                        cardId = null
                        writtenUid = null
                        message("NFC card written, read back and activated.")
                        loadPending()
                    }
                    current != null -> message("Tap the same physical card again.")
                }
            } catch (e: Exception) {
                message(e.message ?: "NFC operation failed.")
            } finally { readerBusy.set(false) }
        }
    }
}
