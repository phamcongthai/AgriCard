package vn.agricard.mobile

import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

data class MqttConfig(
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val secret: String
)

data class TelemetrySnapshot(
    val deviceId: String = "",
    val temperature: Double = 0.0,
    val humidity: Double = 0.0,
    val soilMoisture: Double = 0.0,
    val lightLevel: Double = 0.0,
    val timestamp: Long = 0L,
    val sensorError: Boolean = false
)

data class HardwareStatusSnapshot(
    val deviceId: String = "",
    val online: Boolean = false,
    val event: String = "",
    val pumpOn: Boolean = false,
    val autoMode: Boolean = false,
    val soilMoisture: Double = 0.0
)

class MqttClientManager(private val config: MqttConfig) {
    private var client: MqttAsyncClient? = null
    private val telemetryListeners = CopyOnWriteArrayList<(TelemetrySnapshot) -> Unit>()
    private val statusListeners = CopyOnWriteArrayList<(HardwareStatusSnapshot) -> Unit>()

    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var lastDeviceId: String = "esp_80f3daa98ab8"
        private set
    @Volatile var latestTelemetry: TelemetrySnapshot? = null
        private set
    @Volatile var latestStatus: HardwareStatusSnapshot = HardwareStatusSnapshot()
        private set

    fun addTelemetryListener(listener: (TelemetrySnapshot) -> Unit) {
        telemetryListeners.add(listener)
    }

    fun addStatusListener(listener: (HardwareStatusSnapshot) -> Unit) {
        statusListeners.add(listener)
    }

    fun connect(onResult: ((Boolean, String?) -> Unit)? = null) {
        if (config.host.isBlank()) {
            onResult?.invoke(false, "MQTT_HOST is not configured")
            return
        }
        val uri = "ssl://${config.host}:${config.port}"
        val clientId = "agricard-android-${UUID.randomUUID().toString().substring(0, 8)}"
        try {
            val c = MqttAsyncClient(uri, clientId, MemoryPersistence())
            client = c
            c.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    isConnected = true
                    subscribe()
                    onResult?.invoke(true, null)
                }

                override fun connectionLost(cause: Throwable?) {
                    isConnected = false
                    latestStatus = latestStatus.copy(online = false)
                    statusListeners.forEach { it(latestStatus) }
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    handleMessage(topic, String(message.payload, Charsets.UTF_8))
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) {}
            })

            val opts = MqttConnectOptions().apply {
                isAutomaticReconnect = true
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = 30
                if (config.username.isNotBlank()) userName = config.username
                if (config.password.isNotBlank()) password = config.password.toCharArray()
            }
            c.connect(opts, null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) {
                    isConnected = true
                    subscribe()
                    onResult?.invoke(true, null)
                }

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    isConnected = false
                    onResult?.invoke(false, exception?.message ?: "MQTT connect failed")
                }
            })
        } catch (e: Exception) {
            isConnected = false
            onResult?.invoke(false, e.message)
        }
    }

    private fun subscribe() {
        val c = client ?: return
        if (!c.isConnected) return
        try {
            c.subscribe("sensors/+/data", 1)
            c.subscribe("sensors/+/status", 1)
        } catch (_: Exception) {}
    }

    private fun handleMessage(topic: String, payload: String) {
        try {
            val json = JSONObject(payload)
            val devId = json.optString("deviceId", "").ifBlank { lastDeviceId }
            lastDeviceId = devId
            if (topic.endsWith("/data")) {
                if (config.secret.isNotBlank() && json.has("secret") && json.optString("secret") != config.secret) {
                    return
                }
                val temp = json.optDouble("temperature", -999.0)
                val hum = json.optDouble("humidity", -999.0)
                val error = temp == -999.0 || hum == -999.0
                val snap = TelemetrySnapshot(
                    deviceId = devId,
                    temperature = temp,
                    humidity = hum,
                    soilMoisture = json.optDouble("soilMoisture", 0.0),
                    lightLevel = json.optDouble("lightLevel", 0.0),
                    timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                    sensorError = error
                )
                if (!error) {
                    latestTelemetry = snap
                    telemetryListeners.forEach { it(snap) }
                }
            } else if (topic.endsWith("/status")) {
                val snap = HardwareStatusSnapshot(
                    deviceId = devId,
                    online = true,
                    event = json.optString("event", ""),
                    pumpOn = json.optBoolean("pumpOn", false),
                    autoMode = json.optBoolean("autoMode", false),
                    soilMoisture = json.optDouble("soilMoisture", 0.0)
                )
                latestStatus = snap
                statusListeners.forEach { it(snap) }
            }
        } catch (_: Exception) {}
    }

    fun publishCommand(deviceId: String = lastDeviceId, payload: JSONObject) {
        val c = client ?: throw IllegalStateException("MQTT client not initialized")
        if (!c.isConnected) throw IllegalStateException("MQTT broker not connected")
        payload.put("secret", config.secret)
        val msg = MqttMessage(payload.toString().toByteArray(Charsets.UTF_8)).apply { qos = 1 }
        c.publish("control/$deviceId/command", msg)
    }

    fun disconnect() {
        try {
            client?.let {
                if (it.isConnected) it.disconnect()
                it.close()
            }
        } catch (_: Exception) {}
        isConnected = false
    }
}
