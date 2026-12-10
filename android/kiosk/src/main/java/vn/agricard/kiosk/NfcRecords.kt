package vn.agricard.kiosk

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable

/** NTAG215 stores an encrypted NDEF text record. No PIN or key is written to the tag. */
internal object NfcRecords {
    fun read(tag: Tag): String {
        val tech = Ndef.get(tag) ?: error("Thẻ chưa được định dạng NDEF.")
        tech.connect()
        try {
            val message = tech.ndefMessage ?: error("Thẻ chưa có dữ liệu AgriCard.")
            val record = message.records.firstOrNull() ?: error("Thẻ NDEF trống.")
            require(record.tnf == NdefRecord.TNF_WELL_KNOWN &&
                record.type.contentEquals(NdefRecord.RTD_TEXT)) { "Không phải bản ghi AgriCard." }
            val payload = record.payload
            require(payload.isNotEmpty()) { "Bản ghi NFC trống." }
            val languageLength = payload[0].toInt() and 0x3f
            require(payload.size > languageLength + 1) { "Bản ghi NFC sai định dạng." }
            val value = String(payload, 1 + languageLength,
                payload.size - 1 - languageLength, Charsets.UTF_8)
            require(value.startsWith("AGC1.") && value.length <= 450) {
                "Không phải thẻ AgriCard hợp lệ."
            }
            return value
        } finally { tech.close() }
    }

    fun write(tag: Tag, value: String) {
        require(value.startsWith("AGC1.") && value.length <= 450)
        val message = NdefMessage(arrayOf(NdefRecord.createTextRecord("en", value)))
        val tech = Ndef.get(tag)
        if (tech != null) {
            tech.connect()
            try {
                require(tech.isWritable) { "Thẻ đã khóa ghi." }
                require(tech.maxSize >= message.toByteArray().size) { "Thẻ không đủ dung lượng." }
                tech.writeNdefMessage(message)
            } finally { tech.close() }
        } else {
            val formatable = NdefFormatable.get(tag) ?: error("Thẻ không hỗ trợ ghi NDEF.")
            formatable.connect()
            try { formatable.format(message) } finally { formatable.close() }
        }
    }

    fun uid(tag: Tag): String = tag.id.joinToString("") { "%02X".format(it) }
}
