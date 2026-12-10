package vn.agricard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class MqttHardwareGateway implements HardwareGateway {
  private static final Logger log = LoggerFactory.getLogger(MqttHardwareGateway.class);

  private final JdbcTemplate db;
  private final ObjectMapper mapper;
  private final boolean enabled;
  private final String host;
  private final int port;
  private final String username;
  private final String password;
  private final String secret;
  private final AtomicReference<String> lastDeviceId;
  private final Map<String, Long> deviceToArea = new ConcurrentHashMap<>();
  private final Map<Long, String> areaToDevice = new ConcurrentHashMap<>();
  private MqttClient client;

  public MqttHardwareGateway(
      JdbcTemplate db,
      ObjectMapper mapper,
      @Value("${agricard.mqtt.enabled:false}") boolean enabled,
      @Value("${agricard.mqtt.host:}") String host,
      @Value("${agricard.mqtt.port:8883}") int port,
      @Value("${agricard.mqtt.username:}") String username,
      @Value("${agricard.mqtt.password:}") String password,
      @Value("${agricard.mqtt.secret:}") String secret,
      @Value("${agricard.mqtt.default-device-id:esp_80f3daa98ab8}") String defaultDeviceId,
      @Value("${agricard.mqtt.default-area-id:1}") long defaultAreaId,
      @Value("${agricard.mqtt.device-area-map:}") String deviceAreaMap) {
    this.db = db;
    this.mapper = mapper;
    this.enabled = enabled;
    this.host = host == null ? "" : host.trim();
    this.port = port;
    this.username = username == null ? "" : username.trim();
    this.password = password == null ? "" : password;
    this.secret = secret == null ? "" : secret.trim();
    String defDev = defaultDeviceId == null ? "" : defaultDeviceId.trim();
    this.lastDeviceId = new AtomicReference<>(defDev);
    if (!defDev.isEmpty() && defaultAreaId > 0) {
      bindDeviceToArea(defDev, defaultAreaId);
    }
    if (deviceAreaMap != null && !deviceAreaMap.isBlank()) {
      for (String entry : deviceAreaMap.split(",")) {
        String[] parts = entry.trim().split("[:=]");
        if (parts.length == 2) {
          try {
            bindDeviceToArea(parts[0].trim(), Long.parseLong(parts[1].trim()));
          } catch (NumberFormatException ignored) {
            log.warn("Invalid MQTT device-area mapping entry: {}", entry);
          }
        }
      }
    }
  }

  private void bindDeviceToArea(String deviceId, long areaId) {
    if (deviceId.isEmpty() || areaId <= 0) return;
    deviceToArea.put(deviceId, areaId);
    areaToDevice.put(areaId, deviceId);
  }

  @PostConstruct
  public void start() {
    if (!enabled || host.isEmpty()) {
      log.info("MQTT hardware gateway is disabled or host is not configured.");
      return;
    }
    String brokerUrl = "ssl://" + host + ":" + port;
    String clientId = "agricard-backend-" + UUID.randomUUID().toString().substring(0, 8);
    try {
      client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
      client.setCallback(
          new MqttCallbackExtended() {
            @Override
            public void connectComplete(boolean reconnect, String serverURI) {
              log.info(
                  "MQTT connected to {} (reconnect={}, bindings={})",
                  serverURI,
                  reconnect,
                  deviceToArea);
              subscribeTopics();
            }

            @Override
            public void connectionLost(Throwable cause) {
              log.warn("MQTT connection lost: {}", cause != null ? cause.getMessage() : "unknown");
            }

            @Override
            public void messageArrived(String topic, MqttMessage message) {
              handleIncoming(topic, new String(message.getPayload(), StandardCharsets.UTF_8));
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {}
          });

      MqttConnectOptions opts = new MqttConnectOptions();
      opts.setAutomaticReconnect(true);
      opts.setCleanSession(true);
      opts.setConnectionTimeout(10);
      opts.setKeepAliveInterval(30);
      if (!username.isEmpty()) {
        opts.setUserName(username);
      }
      if (!password.isEmpty()) {
        opts.setPassword(password.toCharArray());
      }
      client.connect(opts);
    } catch (MqttException e) {
      log.error("Failed to connect to MQTT broker {}: {}", brokerUrl, e.getMessage());
    }
  }

  private void subscribeTopics() {
    if (client == null || !client.isConnected()) return;
    try {
      client.subscribe("sensors/+/data", 1);
      client.subscribe("sensors/+/status", 1);
      log.info("Subscribed to sensors/+/data and sensors/+/status");
    } catch (MqttException e) {
      log.error("Failed to subscribe MQTT topics: {}", e.getMessage());
    }
  }

  private String extractDeviceId(String topic, JsonNode root) {
    if (root.has("deviceId") && !root.get("deviceId").asText().isBlank()) {
      return root.get("deviceId").asText().trim();
    }
    String[] parts = topic.split("/");
    return parts.length >= 2 ? parts[1].trim() : "";
  }

  private void handleIncoming(String topic, String payload) {
    try {
      JsonNode root = mapper.readTree(payload);
      String deviceId = extractDeviceId(topic, root);
      if (deviceId.isEmpty()) return;
      Long areaId = deviceToArea.get(deviceId);
      if (areaId == null) {
        log.debug("Ignoring MQTT message from unbound device {} on {}", deviceId, topic);
        return;
      }
      lastDeviceId.set(deviceId);
      if (topic.endsWith("/data")) {
        handleTelemetry(deviceId, areaId, root);
      } else if (topic.endsWith("/status")) {
        handleStatus(deviceId, areaId, root);
      }
    } catch (Exception e) {
      log.warn("Failed to process MQTT message on {}: {}", topic, e.getMessage());
    }
  }

  private void handleTelemetry(String deviceId, long areaId, JsonNode root) {
    if (!secret.isEmpty() && root.has("secret") && !secret.equals(root.get("secret").asText())) {
      log.warn("Rejected telemetry from {} with invalid MQTT secret", deviceId);
      return;
    }
    double temp = root.path("temperature").asDouble(-999);
    double humidity = root.path("humidity").asDouble(-999);
    if (temp == -999 || humidity == -999) {
      log.warn(
          "Sensor error reported by {} (area={}, temperature={}, humidity={})",
          deviceId,
          areaId,
          temp,
          humidity);
      return;
    }
    insertReading(areaId, "TEMP", temp);
    insertReading(areaId, "HUMIDITY", humidity);
    if (root.has("soilMoisture")) {
      insertReading(areaId, "SOIL", root.path("soilMoisture").asDouble());
    }
    if (root.has("lightLevel")) {
      insertReading(areaId, "LIGHT", root.path("lightLevel").asDouble());
    }
    db.update("UPDATE devices SET online=TRUE WHERE area_id=?", areaId);
  }

  private void insertReading(long areaId, String sensorType, double value) {
    var ids =
        db.queryForList(
            "SELECT id FROM sensors WHERE area_id=? AND type=?", Long.class, areaId, sensorType);
    for (Long id : ids) {
      db.update("INSERT INTO sensor_readings(sensor_id,value) VALUES(?,?)", id, value);
    }
  }

  private void handleStatus(String deviceId, long areaId, JsonNode root) {
    String event = root.path("event").asText("");
    boolean pumpOn = root.path("pumpOn").asBoolean(false);
    boolean autoMode = root.path("autoMode").asBoolean(false);
    JsonNode autoConfig = root.path("autoConfig");
    JsonNode lightConfig = root.path("lightConfig");

    if (autoConfig.isObject()) {
      double threshold = autoConfig.path("threshold").asDouble(30.0);
      int duration = autoConfig.path("duration").asInt(10);
      boolean autoEnabled = autoConfig.path("enabled").asBoolean(autoMode);
      db.update(
          "UPDATE devices SET state=?, auto_enabled=?, threshold=?, duration=?, online=TRUE"
              + " WHERE area_id=? AND type='PUMP'",
          pumpOn,
          autoEnabled,
          threshold,
          duration,
          areaId);
    } else if (root.has("pumpOn")) {
      db.update(
          "UPDATE devices SET state=?, auto_enabled=?, online=TRUE WHERE area_id=? AND type='PUMP'",
          pumpOn,
          autoMode,
          areaId);
    }

    if (lightConfig.isObject()) {
      boolean lightAuto = lightConfig.path("enabled").asBoolean(false);
      double lightThreshold = lightConfig.path("threshold").asDouble(300.0);
      db.update(
          "UPDATE devices SET auto_enabled=?, threshold=?, online=TRUE WHERE area_id=? AND type='LIGHT'",
          lightAuto,
          lightThreshold,
          areaId);
    }
    if ("light_on".equals(event) || "light_off".equals(event)) {
      db.update(
          "UPDATE devices SET state=?, online=TRUE WHERE area_id=? AND type='LIGHT'",
          "light_on".equals(event),
          areaId);
    }
    if ("device_online".equals(event)) {
      db.update("UPDATE devices SET online=TRUE WHERE area_id=?", areaId);
    }
    log.info("Processed MQTT status from {} (area={}, event={})", deviceId, areaId, event);
  }

  @Override
  public boolean isConnected() {
    return client != null && client.isConnected();
  }

  @Override
  public String getLastActiveDeviceId() {
    return lastDeviceId.get();
  }

  @Override
  public String getDeviceIdForArea(long areaId) {
    return areaToDevice.get(areaId);
  }

  @Override
  public boolean isAreaBound(long areaId) {
    return isConnected() && areaToDevice.containsKey(areaId);
  }

  @Override
  public void sendPumpCommand(String deviceId, boolean turnOn) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("secret", secret);
    payload.put("action", turnOn ? "turn_on" : "turn_off");
    payload.put("component", "pump");
    publishCommand(deviceId, payload);
  }

  @Override
  public void sendIrrigateCommand(String deviceId, int durationSeconds) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("secret", secret);
    payload.put("action", "irrigate");
    payload.put("duration", durationSeconds);
    publishCommand(deviceId, payload);
  }

  @Override
  public void sendLightCommand(String deviceId, boolean turnOn) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("secret", secret);
    payload.put("action", turnOn ? "turn_on_light" : "turn_off_light");
    publishCommand(deviceId, payload);
  }

  @Override
  public void updateAutoModeConfig(
      String deviceId, boolean enabled, double threshold, int duration, int cooldown) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("secret", secret);
    payload.put("action", "set_auto_mode");
    payload.put("enabled", enabled);
    payload.put("threshold", threshold);
    payload.put("duration", duration);
    payload.put("cooldown", cooldown);
    publishCommand(deviceId, payload);
  }

  @Override
  public void updateLightConfig(String deviceId, boolean enabled, int threshold) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("secret", secret);
    payload.put("action", "set_light_auto");
    payload.put("enabled", enabled);
    payload.put("threshold", threshold);
    publishCommand(deviceId, payload);
  }

  private void publishCommand(String deviceId, Map<String, Object> payload) {
    if (!isConnected()) {
      throw new IllegalStateException("MQTT broker is not connected.");
    }
    String target = (deviceId == null || deviceId.isBlank()) ? lastDeviceId.get() : deviceId;
    String topic = "control/" + target + "/command";
    try {
      byte[] bytes = mapper.writeValueAsBytes(payload);
      MqttMessage message = new MqttMessage(bytes);
      message.setQos(1);
      client.publish(topic, message);
      log.info("Published MQTT command to {}: {}", topic, payload.get("action"));
    } catch (Exception e) {
      throw new IllegalStateException("Failed to publish MQTT command: " + e.getMessage(), e);
    }
  }

  @PreDestroy
  public void stop() {
    if (client != null) {
      try {
        if (client.isConnected()) {
          client.disconnect();
        }
        client.close();
      } catch (MqttException e) {
        log.warn("Error closing MQTT client: {}", e.getMessage());
      }
    }
  }
}
