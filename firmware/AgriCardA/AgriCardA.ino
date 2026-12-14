// AgriCard | Nhà kính A (area 1) | ESP32 với relay GPIO18 và LED GPIO19.
// Mở cả thư mục AgriCardA trong Arduino IDE. Điền secrets.h rồi nạp sketch này.
// Xem ../README.md và BoardConfig.h. Thử ngõ ra khi chưa nối bơm.
#include <Arduino.h>
#include <WiFi.h>
#include <atomic>
#include <esp_crt_bundle.h>
#include <esp_random.h>
#include <esp_sntp.h>
#include <mqtt_client.h>
#include "Hardware.h"
#if __has_include("secrets.h")
#include "secrets.h"
#else
#include "secrets.example.h"
#endif

Sensors sensors;
Channel pump{agri::PUMP, PUMP_PIN, PUMP_ACTIVE, "seq1",
             "agricard/v1/devices/1/commands", "agricard/v1/devices/1/events"};
Channel lamp{agri::LAMP, LAMP_PIN, LAMP_ACTIVE, "seq2",
             "agricard/v1/devices/2/commands", "agricard/v1/devices/2/events"};
Channel *channels[] = {&pump, &lamp};
nvs_handle_t storage;
esp_mqtt_client_handle_t client = nullptr;
bool useNetwork = false, clockStarted = false;
std::atomic<bool> subscribed{false};
std::atomic<uint32_t> lastSyncEpoch{0};
std::atomic<uint32_t> generation{0};
uint32_t currentSession = 0, lastBeat = 0;
bool online = false;
struct Frame {
  Channel *target;
  uint32_t session;
  size_t length;
  char wire[agri::MAX_COMMAND];
};
QueueHandle_t inbox;

// Re-sync every hour. Stop accepting commands if two consecutive syncs are missed.
bool clockReady() {
  const uint32_t last = lastSyncEpoch.load();
  const int64_t now = time(nullptr);
  return last >= 1704067200 && now >= last && now - last < 7200;
}

// MQTT only queues frames. The loop handles the outputs and replay counters.
void onMqtt(void *, esp_event_base_t, int32_t type, void *data) {
  auto e = static_cast<esp_mqtt_event_handle_t>(data);
  static int waiting = 0;
  static bool failed = false;
  if (type == MQTT_EVENT_CONNECTED) {
    subscribed = false;
    ++generation;
    failed = false;
    waiting = 0;
    for (auto *ch : channels) {
      if (ch->enabled()) {
        if (esp_mqtt_client_subscribe_single(e->client, ch->commands, 1) < 0) {
          Serial.printf("Cannot subscribe to device %d. Check MQTT connection.\n", ch->id);
          failed = true;
        }
        else ++waiting;
      }
    }
  } else if (type == MQTT_EVENT_SUBSCRIBED) {
    if (!e->data || e->data_len != 1 || e->data[0] != 1) failed = true;
    if (--waiting == 0) {
      subscribed = !failed;
      Serial.println(failed ? "Check MQTT subscribe ACL/QoS." : "MQTT ready (QoS 1).");
    }
  } else if (type == MQTT_EVENT_DISCONNECTED || type == MQTT_EVENT_ERROR) {
    subscribed = false;
    ++generation;
    Serial.println("MQTT unavailable. Check TLS, broker, credentials and ACL.");
  } else if (type == MQTT_EVENT_DATA && subscribed && e->topic && !e->retain && e->qos == 1 &&
             e->current_data_offset == 0 && e->data_len > 0 && e->data_len == e->total_data_len &&
             size_t(e->data_len) <= agri::MAX_COMMAND) {
    for (auto *ch : channels) {
      if (ch->enabled() && size_t(e->topic_len) == strlen(ch->commands) &&
          memcmp(e->topic, ch->commands, e->topic_len) == 0) {
        Frame frame{ch, generation.load(), size_t(e->data_len)};
        memcpy(frame.wire, e->data, frame.length);
        if (!xQueueSend(inbox, &frame, 0)) Serial.println("Command queue full.");
        break;
      }
    }
  }
}

bool startMqtt() {
  esp_mqtt_client_config_t cfg{};
  cfg.broker.address.hostname = MQTT_HOST;
  cfg.broker.address.port = 8883;
  cfg.broker.address.transport = MQTT_TRANSPORT_OVER_SSL;
  cfg.broker.verification.crt_bundle_attach = esp_crt_bundle_attach;
  cfg.credentials.username = MQTT_USERNAME;
  cfg.credentials.authentication.password = MQTT_PASSWORD;
  cfg.session.keepalive = 10;
  cfg.network.timeout_ms = 3000;
  cfg.network.reconnect_timeout_ms = 5000;
  cfg.buffer.size = 2048;
  cfg.task.stack_size = 8192;
  cfg.outbox.limit = 16384;
  client = esp_mqtt_client_init(&cfg);
  return client && esp_mqtt_client_register_event(client, MQTT_EVENT_ANY, onMqtt, nullptr) == ESP_OK &&
         esp_mqtt_client_start(client) == ESP_OK;
}

std::string eventId() {
  uint8_t bytes[16];
  esp_fill_random(bytes, sizeof(bytes));
  bytes[6] = (bytes[6] & 15) | 0x40;
  bytes[8] = (bytes[8] & 63) | 0x80;
  std::string id;
  const char *digits = "0123456789abcdef";
  for (size_t i = 0; i < sizeof(bytes); ++i) {
    if (i == 4 || i == 6 || i == 8 || i == 10) id += '-';
    id += digits[bytes[i] >> 4];
    id += digits[bytes[i] & 15];
  }
  return id;
}

bool connectedNow() {
  return WiFi.status() == WL_CONNECTED && clockReady() && subscribed &&
         generation == currentSession;
}

bool publishEvent(Channel &ch, const char *commandId, bool accepted) {
  if (!connectedNow()) return false;
  JsonDocument event;
  event["v"] = 1;
  event["device"] = ch.id;
  event["area"] = agri::AREA;
  event["time"] = int64_t(time(nullptr));
  event["eventId"] = eventId();
  event["state"] = ch.output.on;
  event["auto"] = ch.output.automatic;
  event["duration"] = ch.output.duration;
  event["threshold"] = ch.output.threshold;
  if (commandId) {
    event["commandId"] = commandId;
    event["accepted"] = accepted;
  } else if (ch.id == agri::PUMP || !pump.enabled()) {
    sensors.append(event);
  }
  std::string wire;
  return agri::encode(ch.key, event, wire) &&
         esp_mqtt_client_enqueue(client, ch.events, wire.c_str(), wire.size(), 1, 0, true) >= 0;
}

void stopAll() {
  pump.off();
  lamp.off();
  if (online) Serial.println("Outputs OFF. Waiting for a healthy connection.");
  online = false;
}

void processOne() {
  Frame frame;
  if (!xQueueReceive(inbox, &frame, 0) || frame.session != currentSession) return;
  Channel &ch = *frame.target;
  agri::Command command{};
  if (!agri::decode(ch.key, frame.wire, frame.length, ch.id, ch.lastSeq, time(nullptr), command)) {
    Serial.printf("Rejected command for device %d.\n", ch.id);
    return;
  }
  if (!ch.reserve(storage, command.seq) || !connectedNow() || command.expires <= time(nullptr)) {
    stopAll();
    return;
  }
  bool accepted = ch.output.apply(ch.id, command, millis(), sensors.soil, ALLOW_AUTO);
  if (accepted) accepted = ch.drive();
  if (!publishEvent(ch, command.id, accepted)) stopAll();
  Serial.printf("Device %d command %s: %s\n", ch.id, command.id, accepted ? "applied" : "refused");
}

void setup() {
  Serial.begin(115200);
  bool pumpOk = pump.begin(), lampOk = lamp.begin();
  sensors.begin();
  Serial.println("AgriCard A | DHT11 + soil + light every 2.5s | ~ estimate | nan unavailable");
  for (auto *ch : channels) {
    Serial.printf("Device %d GPIO%d: %s\n", ch->id, ch->pin,
                  !ch->enabled() ? "disabled" : ch->active ? "active HIGH" : "active LOW");
  }
  if (!pumpOk || !lampOk) {
    stopAll();
    Serial.println("GPIO or pump cutoff timer failed. MQTT off.");
    return;
  }
  if (!pump.enabled() && !lamp.enabled()) {
    Serial.println("USB test: both outputs disabled, MQTT off.");
    return;
  }
  if (!*WIFI_SSID || !*WIFI_PASSWORD || !*MQTT_HOST || !*MQTT_USERNAME || !*MQTT_PASSWORD ||
      strpbrk(MQTT_HOST, ":/ \t\r\n")) {
    Serial.println("USB test: outputs OFF. Check Wi-Fi and MQTT fields in secrets.h.");
    return;
  }
  if (nvs_open("agricard-a", NVS_READWRITE, &storage) != ESP_OK ||
      !pump.load(storage, PUMP_KEY_HEX) || !lamp.load(storage, LAMP_KEY_HEX) ||
      (pump.enabled() && lamp.enabled() && !memcmp(pump.key, lamp.key, 32))) {
    stopAll();
    Serial.println("MQTT off. Check NVS and distinct 64-hex keys for IDs 1 and 2.");
    return;
  }
  inbox = xQueueCreate(4, sizeof(Frame));
  if (!inbox) {
    Serial.println("Cannot allocate MQTT command queue. Outputs OFF.");
    return;
  }
  useNetwork = true;
  WiFi.persistent(false);
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  Serial.println("Connecting to Wi-Fi...");
}

void loop() {
  delay(10);
  sensors.poll(millis());
  if (!useNetwork) return;
  if (WiFi.status() != WL_CONNECTED) {
    if (online) stopAll();
    xQueueReset(inbox);
    static uint32_t lastRetry = millis();
    if (millis() - lastRetry >= 30000) {
      lastRetry = millis();
      Serial.println("Waiting for Wi-Fi. Retrying...");
      WiFi.reconnect();
    }
    return;
  }
  if (!clockStarted) {
    clockStarted = true;
    Serial.println("Wi-Fi ready. Synchronizing time via NTP...");
    esp_sntp_set_sync_interval(3600000);
    esp_sntp_set_time_sync_notification_cb([](timeval *tv) { lastSyncEpoch = tv->tv_sec; });
    configTime(0, 0, "pool.ntp.org", "time.cloudflare.com", "time.google.com");
  }
  if (!clockReady()) {
    if (online) stopAll();
    xQueueReset(inbox);
    return;
  }
  if (!client) {
    Serial.println("NTP ready. Connecting to HiveMQ over TLS...");
    if (!startMqtt()) {
      stopAll();
      useNetwork = false;
      Serial.println("MQTT startup failed.");
      return;
    }
  }
  if (currentSession != generation) {
    stopAll();
    currentSession = generation;
  }
  if (!connectedNow()) {
    if (online) stopAll();
    return;
  }
  const uint32_t now = millis();
  bool wasOn = pump.output.on, wasAuto = pump.output.automatic;
  pump.output.tick(now, sensors.soil);
  if ((wasOn != pump.output.on || wasAuto != pump.output.automatic) && !pump.drive()) {
    stopAll();
    return;
  }
  if (!online || now - lastBeat >= 5000 || wasOn != pump.output.on || wasAuto != pump.output.automatic) {
    for (auto *ch : channels) {
      if (ch->enabled() && !publishEvent(*ch, nullptr, false)) {
        stopAll();
        return;
      }
    }
    lastBeat = now;
    online = true;
  }
  processOne();
}
