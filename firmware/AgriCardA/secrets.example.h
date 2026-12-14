#pragma once

// Chỉ điền trong secrets.h. Nếu chưa có, sao chép file này thành secrets.h.
// Wi-Fi 2,4 GHz tại nơi đặt ESP32.
constexpr char WIFI_SSID[] = "";
constexpr char WIFI_PASSWORD[] = "";

// HiveMQ Cloud. Chỉ nhập hostname, bỏ ssl:// và :8883.
// Dùng tài khoản MQTT của ESP32 có quyền với hai thiết bị 1 và 2.
constexpr char MQTT_HOST[] = "";
constexpr char MQTT_USERNAME[] = "";
constexpr char MQTT_PASSWORD[] = "";

// Render → AGRI_DEVICE_CONFIG_JSON. Mỗi dòng chỉ chứa 64 ký tự hex của một khóa.
constexpr char PUMP_KEY_HEX[] = "";  // Bơm,  "1" → "key"
constexpr char LAMP_KEY_HEX[] = "";  // Đèn,  "2" → "key"

// Kiểm tra PUMP_ACTIVE và LAMP_ACTIVE trong BoardConfig.h trước khi nạp.
