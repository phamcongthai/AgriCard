package vn.agricard.mobile

import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

class ApiFailure(val status: Int, message: String) : Exception(message)

/** Direct JSON REST client. No browser, JavaScript bridge or WebView. Token stays in memory. */
class ApiClient(var server: String) {
    @Volatile var token = ""
    fun call(path: String, body: JSONObject? = null): JSONObject = JSONObject(exchange(path, body))
    fun callArray(path: String): JSONArray = JSONArray(exchange(path, null))
    private fun exchange(path: String, body: JSONObject?): String {
        val connection = URL(server.trimEnd('/') + "/api" + path).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.setRequestProperty("Accept", "application/json")
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val error = runCatching { JSONObject(text).optString("error") }.getOrNull()
                throw ApiFailure(status, error?.takeIf { it.isNotBlank() } ?: "Máy chủ trả dữ liệu không hợp lệ. Kiểm tra địa chỉ backend.")
            }
            return text
        } finally { connection.disconnect() }
    }
}
