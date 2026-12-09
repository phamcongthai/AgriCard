package vn.agricard.mobile

import org.json.JSONObject

enum class IoTDataMode {
    BACKEND_API,
    DIRECT_MQTT
}

interface IoTDataSource {
    val mode: IoTDataMode
    fun isHardwareOnline(): Boolean
    fun sendPumpCommand(deviceId: Long, turnOn: Boolean, callback: (Boolean, String?) -> Unit)
    fun sendIrrigateCommand(deviceId: Long, durationSeconds: Int, callback: (Boolean, String?) -> Unit)
    fun sendLightCommand(deviceId: Long, turnOn: Boolean, callback: (Boolean, String?) -> Unit)
    fun updateAutoModeConfig(
        deviceId: Long,
        enabled: Boolean,
        threshold: Double,
        duration: Int,
        cooldown: Int = 3600,
        callback: (Boolean, String?) -> Unit
    )
}

class HardwareRepository(
    private val api: ApiClient,
    private val mqtt: MqttClientManager? = null,
    @Volatile override var mode: IoTDataMode = IoTDataMode.BACKEND_API
) : IoTDataSource {

    override fun isHardwareOnline(): Boolean {
        return when (mode) {
            IoTDataMode.DIRECT_MQTT -> mqtt?.isConnected == true && mqtt.latestStatus.online
            IoTDataMode.BACKEND_API -> mqtt?.latestStatus?.online ?: true
        }
    }

    override fun sendPumpCommand(deviceId: Long, turnOn: Boolean, callback: (Boolean, String?) -> Unit) {
        if (mode == IoTDataMode.DIRECT_MQTT && mqtt?.isConnected == true) {
            try {
                mqtt.publishCommand(
                    payload = JSONObject()
                        .put("action", if (turnOn) "turn_on" else "turn_off")
                        .put("component", "pump")
                )
                callback(true, null)
            } catch (e: Exception) {
                callback(false, e.message)
            }
            return
        }
        try {
            api.call(
                "/kiosk/devices/$deviceId/command",
                JSONObject().put("action", if (turnOn) "ON" else "OFF")
            )
            callback(true, null)
        } catch (e: Exception) {
            callback(false, e.message)
        }
    }

    override fun sendIrrigateCommand(
        deviceId: Long,
        durationSeconds: Int,
        callback: (Boolean, String?) -> Unit
    ) {
        if (mode == IoTDataMode.DIRECT_MQTT && mqtt?.isConnected == true) {
            try {
                mqtt.publishCommand(
                    payload = JSONObject()
                        .put("action", "irrigate")
                        .put("duration", durationSeconds)
                )
                callback(true, null)
            } catch (e: Exception) {
                callback(false, e.message)
            }
            return
        }
        try {
            api.call(
                "/kiosk/devices/$deviceId/command",
                JSONObject().put("action", "IRRIGATE").put("duration", durationSeconds)
            )
            callback(true, null)
        } catch (e: Exception) {
            callback(false, e.message)
        }
    }

    override fun sendLightCommand(deviceId: Long, turnOn: Boolean, callback: (Boolean, String?) -> Unit) {
        if (mode == IoTDataMode.DIRECT_MQTT && mqtt?.isConnected == true) {
            try {
                mqtt.publishCommand(
                    payload = JSONObject()
                        .put("action", if (turnOn) "turn_on_light" else "turn_off_light")
                )
                callback(true, null)
            } catch (e: Exception) {
                callback(false, e.message)
            }
            return
        }
        try {
            api.call(
                "/kiosk/devices/$deviceId/command",
                JSONObject().put("action", if (turnOn) "ON" else "OFF")
            )
            callback(true, null)
        } catch (e: Exception) {
            callback(false, e.message)
        }
    }

    override fun updateAutoModeConfig(
        deviceId: Long,
        enabled: Boolean,
        threshold: Double,
        duration: Int,
        cooldown: Int,
        callback: (Boolean, String?) -> Unit
    ) {
        if (mode == IoTDataMode.DIRECT_MQTT && mqtt?.isConnected == true) {
            try {
                mqtt.publishCommand(
                    payload = JSONObject()
                        .put("action", "set_auto_mode")
                        .put("enabled", enabled)
                        .put("threshold", threshold)
                        .put("duration", duration)
                        .put("cooldown", cooldown)
                )
                callback(true, null)
            } catch (e: Exception) {
                callback(false, e.message)
            }
            return
        }
        try {
            api.call(
                "/kiosk/devices/$deviceId/command",
                JSONObject()
                    .put("action", "AUTO")
                    .put("enabled", enabled)
                    .put("threshold", threshold)
                    .put("duration", duration)
            )
            callback(true, null)
        } catch (e: Exception) {
            callback(false, e.message)
        }
    }
}
