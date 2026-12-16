#pragma once

// ESP32-WROOM. Số GPIO theo đúng chương trình cũ của nhóm.
constexpr int DHT_PIN = 4;     // DHT11 DATA
constexpr int SOIL_PIN = 34;   // ADC1, AOUT
constexpr int PHOTO_PIN = 32;  // ADC1, AO. GPIO33 (DO) vẫn để trống như logic cũ.
constexpr int PUMP_PIN = 18;   // IN relay, bơm ID 1
constexpr int LAMP_PIN = 19;   // Tín hiệu LED, đèn ID 2

// 1 = HIGH bật, 0 = LOW bật, -1 = bỏ qua ngõ ra (tháo dây điều khiển).
// Code cũ dùng HIGH bật và LOW tắt cả hai. Thử lúc bơm chưa nối vào relay.
constexpr int PUMP_ACTIVE = 1;
constexpr int LAMP_ACTIVE = 1;
static_assert(PUMP_ACTIVE >= -1 && PUMP_ACTIVE <= 1 && LAMP_ACTIVE >= -1 && LAMP_ACTIVE <= 1);
static_assert(PUMP_PIN != LAMP_PIN, "Pump and lamp must use distinct GPIOs");

// Khi chưa hiệu chuẩn, dùng công thức cũ để hiển thị, không dùng để tưới tự động.
constexpr bool USE_LEGACY_ESTIMATES = true;
constexpr int SOIL_DRY = -1;
constexpr int SOIL_WET = -1;
// Two reference points measured with a lux meter. Never report raw ADC as lux.
constexpr int PHOTO_A = -1;
constexpr float LUX_A = -1;
constexpr int PHOTO_B = -1;
constexpr float LUX_B = -1;

// Max duration for timed IRRIGATE / AUTO commands (matches API/protocol 1..300s).
constexpr int PUMP_MAX_SECONDS = 300;
static_assert(PUMP_MAX_SECONDS >= 1 && PUMP_MAX_SECONDS <= 300);
constexpr bool ALLOW_AUTO = false;  // Only enable after testing the probe and pump.
static_assert(!ALLOW_AUTO || (SOIL_DRY > 0 && SOIL_DRY < 4095 && SOIL_WET > 0 && SOIL_WET < 4095 &&
              (SOIL_DRY - SOIL_WET >= 100 || SOIL_WET - SOIL_DRY >= 100)),
              "Calibrate SOIL_DRY and SOIL_WET before enabling AUTO");
