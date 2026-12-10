package vn.agricard;

import com.fasterxml.jackson.databind.*;
import jakarta.annotation.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** MQTT transport. Only authenticated, fresh device messages can update DB state. */
@Component
public class MqttDevices implements MqttCallbackExtended {
  final JdbcTemplate db;
  final ObjectMapper json = new ObjectMapper();
  final Map<String, String> keys = new HashMap<>();
  MqttClient client;

  public MqttDevices(JdbcTemplate db) {
    this.db = db;
  }

  @PostConstruct
  public void start() throws Exception {
    String uri = System.getenv("AGRI_MQTT_URI");
    if (uri == null || uri.isBlank()) return; // Viewing/provisioning works; commands fail closed.
    if (!uri.startsWith("ssl://")) throw new IllegalArgumentException("MQTT requires TLS");
    String configJson = System.getenv("AGRI_DEVICE_CONFIG_JSON");
    var config = json.readTree(configJson != null && !configJson.isBlank() ? configJson
        : Files.readString(Path.of(System.getenv("AGRI_DEVICE_CONFIG"))));
    config.fields().forEachRemaining(e -> keys.put(e.getKey(), e.getValue().get("key").asText()));
    client = new MqttClient(uri, "agricard-backend", new MemoryPersistence());
    client.setCallback(this);
    var options = new MqttConnectOptions();
    if (System.getenv("AGRI_MQTT_P12") != null) {
      KeyStore store = KeyStore.getInstance("PKCS12");
      char[] password = System.getenv("AGRI_TLS_PASSWORD").toCharArray();
      try (var in = Files.newInputStream(Path.of(System.getenv("AGRI_MQTT_P12")))) {
        store.load(in, password);
      }
      var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      km.init(store, password);
      KeyStore trust = KeyStore.getInstance("PKCS12");
      trust.load(null, null);
      try (var in = Files.newInputStream(Path.of(System.getenv("AGRI_MQTT_CA")))) {
        trust.setCertificateEntry("agricard-ca",
            java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in));
      }
      var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tm.init(trust);
      SSLContext tls = SSLContext.getInstance("TLS");
      tls.init(km.getKeyManagers(), tm.getTrustManagers(), null);
      options.setSocketFactory(tls.getSocketFactory());
    } else {
      String username = System.getenv("AGRI_MQTT_USERNAME");
      String password = System.getenv("AGRI_MQTT_PASSWORD");
      if (username == null || password == null)
        throw new IllegalArgumentException("Cloud MQTT credentials are required");
      options.setUserName(username);
      options.setPassword(password.toCharArray());
    }
    options.setHttpsHostnameVerificationEnabled(true);
    options.setAutomaticReconnect(true);
    client.connect(options);
  }

  public void connectComplete(boolean reconnect, String uri) {
    try {
      client.subscribe("agricard/v1/devices/+/events", 1);
    } catch (Exception e) {
      System.err.println("MQTT subscription unavailable");
    }
  }

  public void connectionLost(Throwable reason) {
    db.update("UPDATE devices SET online=false");
  }

  public void deliveryComplete(IMqttDeliveryToken token) {}

  public void send(
      long device,
      long area,
      long logId,
      String action,
      int duration,
      double threshold,
      boolean enabled) {
    if (client == null || !client.isConnected() || !keys.containsKey(Long.toString(device)))
      throw new Api.Fault(503, "MQTT chưa sẵn sàng hoặc thiết bị chưa được cấp khóa.");
    try {
      long seq =
          db.queryForObject(
              "INSERT INTO mqtt_sequences(device_id,seq) VALUES(?,1) "
                  + "ON CONFLICT(device_id) DO UPDATE SET seq=mqtt_sequences.seq+1 RETURNING seq",
              Long.class,
              device);
      var payload = new LinkedHashMap<String, Object>();
      payload.put("v", 1);
      payload.put("id", Long.toString(logId));
      payload.put("seq", seq);
      payload.put("device", device);
      payload.put("area", area);
      payload.put("action", action);
      payload.put("duration", duration);
      payload.put("threshold", threshold);
      payload.put("enabled", enabled);
      payload.put("expires", System.currentTimeMillis() / 1000 + 15);
      String encoded = Base64.getEncoder().encodeToString(json.writeValueAsBytes(payload));
      byte[] envelope =
          json.writeValueAsBytes(
              Map.of(
                  "payload", encoded, "mac", DeviceEnvelope.mac(keys.get("" + device), encoded)));
      client.publish("agricard/v1/devices/" + device + "/commands", envelope, 1, false);
      CompletableFuture.delayedExecutor(20, TimeUnit.SECONDS)
          .execute(() -> {
            db.update(
                "UPDATE action_logs SET status='FAILED',detail='Không nhận ACK đúng"
                    + " hạn',completed_at=now() WHERE id=? AND status='SENT'",
                logId);
          });
    } catch (Api.Fault e) {
      throw e;
    } catch (Exception e) {
      throw new Api.Fault(503, "Không gửi được lệnh MQTT.");
    }
  }

  public void messageArrived(String topic, MqttMessage message) throws Exception {
    if (message.isRetained() || message.getPayload().length > 16000) return;
    String device = topic.split("/")[3];
    String key = keys.get(device);
    if (key == null) return;
    var envelope = json.readTree(message.getPayload());
    String payload = envelope.path("payload").asText();
    if (!DeviceEnvelope.valid(key, payload, envelope.path("mac").asText())) return;
    var p = json.readTree(Base64.getDecoder().decode(payload));
    if (p.path("v").asInt() != 1
        || !device.equals(p.path("device").asText())
        || Math.abs(System.currentTimeMillis() / 1000 - p.path("time").asLong()) > 30) return;
    String eventId = p.path("eventId").asText();
    if (!eventId.matches("[a-f0-9-]{36}")) return;
    if (db.update(
            "INSERT INTO command_nonces(id) VALUES(?) ON CONFLICT DO NOTHING", "mqtt-" + eventId)
        != 1) return;
    long did = Long.parseLong(device);
    var known = db.queryForList("SELECT area_id FROM devices WHERE id=?", did);
    if (known.isEmpty()) return;
    long area = ((Number) known.getFirst().get("area_id")).longValue();
    if (area != p.path("area").asLong()) return;
    db.update(
        "UPDATE devices SET online=true,state=?,auto_enabled=?,threshold=?,duration=? WHERE id=?",
        p.path("state").asBoolean(),
        p.path("auto").asBoolean(),
        p.path("threshold").asDouble(),
        p.path("duration").asInt(),
        did);
    db.update(
        "INSERT INTO device_heartbeats(device_id,last_seen) VALUES(?,now()) ON CONFLICT(device_id)"
            + " DO UPDATE SET last_seen=now()",
        did);
    if (p.has("commandId"))
      db.update(
          "UPDATE action_logs SET status=?,detail='MQTT ACK đã xác thực',completed_at=now() WHERE"
              + " id=? AND device_id=? AND status='SENT' AND created_at>now()-interval '20"
              + " seconds'",
          p.path("accepted").asBoolean() ? "SUCCESS" : "FAILED",
          Long.parseLong(p.path("commandId").asText()),
          did);
    var readings = p.path("readings");
    for (String type : List.of("TEMP", "HUMIDITY", "SOIL", "LIGHT"))
      if (readings.has(type)) {
        double value = readings.get(type).asDouble(Double.NaN);
        if (Double.isFinite(value) && value >= 0 && value <= (type.equals("LIGHT") ? 100000 : 100))
          db.update(
              "INSERT INTO sensor_readings(sensor_id,value) SELECT id,? FROM sensors WHERE"
                  + " area_id=? AND type=?",
              value,
              area,
              type);
      }
  }

  @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 10000)
  public void offline() {
    db.update(
        "DELETE FROM command_nonces WHERE id LIKE 'mqtt-%' AND created_at<now()-interval '60"
            + " seconds'");
    if (client != null)
      db.update(
          "UPDATE devices SET online=false WHERE id NOT IN (SELECT device_id FROM device_heartbeats"
              + " WHERE last_seen>now()-interval '20 seconds')");
  }

  @PreDestroy
  public void stop() throws Exception {
    if (client != null) {
      if (client.isConnected()) client.disconnect();
      client.close();
    }
  }
}
