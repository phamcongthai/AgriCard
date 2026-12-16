#pragma once

#include <Arduino.h>
#include <driver/gpio.h>
#include <esp_rom_sys.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/portmacro.h>
#include <nvs.h>
#include "Control.h"

struct Sensors {
  float temperature = NAN, humidity = NAN, soil = NAN, lux = NAN;
  uint32_t lastSample = 0;
  portMUX_TYPE dhtMux = portMUX_INITIALIZER_UNLOCKED;

  void begin() {
    auto pin = static_cast<gpio_num_t>(DHT_PIN);
    gpio_reset_pin(pin);
    gpio_set_pull_mode(pin, GPIO_PULLUP_ONLY);
    gpio_set_direction(pin, GPIO_MODE_INPUT);
    analogReadResolution(12);
    analogSetPinAttenuation(SOIL_PIN, ADC_11db);
    analogSetPinAttenuation(PHOTO_PIN, ADC_11db);
  }

  static int waitLevel(gpio_num_t pin, int level, int maxUs) {
    const int64_t start = esp_timer_get_time();
    while (gpio_get_level(pin) == level) {
      if (esp_timer_get_time() - start > maxUs) return -1;
    }
    return static_cast<int>(esp_timer_get_time() - start);
  }

  // Native ESP-IDF DHT11 read with real microsecond timeouts (worst case < 6 ms, never trips IWDT).
  bool readDht11() {
    const auto pin = static_cast<gpio_num_t>(DHT_PIN);
    gpio_set_level(pin, 0);
    gpio_set_direction(pin, GPIO_MODE_OUTPUT);
    delay(20);
    gpio_set_direction(pin, GPIO_MODE_INPUT);
    gpio_set_pull_mode(pin, GPIO_PULLUP_ONLY);
    esp_rom_delay_us(5);

    int lowUs[40], highUs[40];
    bool ok = true;
    portENTER_CRITICAL(&dhtMux);
    if (waitLevel(pin, 1, 100) < 0 || waitLevel(pin, 0, 150) < 0 || waitLevel(pin, 1, 150) < 0) {
      ok = false;
    } else {
      for (int i = 0; i < 40; ++i) {
        lowUs[i] = waitLevel(pin, 0, 120);
        highUs[i] = waitLevel(pin, 1, 120);
        if (lowUs[i] < 0 || highUs[i] < 0) {
          ok = false;
          break;
        }
      }
    }
    portEXIT_CRITICAL(&dhtMux);
    if (!ok) return false;

    uint8_t data[5] = {};
    for (int i = 0; i < 40; ++i) {
      data[i / 8] <<= 1;
      if (highUs[i] > lowUs[i]) data[i / 8] |= 1;
    }
    if (data[4] != static_cast<uint8_t>(data[0] + data[1] + data[2] + data[3])) return false;
    humidity = data[0] + data[1] * 0.1f;
    float t = data[2] + (data[3] & 0x0f) * 0.1f;
    if (data[3] & 0x80) t = -t;
    temperature = t;
    return true;
  }

  int average(int pin) {
    int sum = 0;
    for (int i = 0; i < 16; ++i) sum += analogRead(pin);
    return sum / 16;
  }

  void poll(uint32_t now) {
    if (now - lastSample < 2500) return;
    lastSample = now;
    if (!readDht11()) {
      temperature = NAN;
      humidity = NAN;
    }
    int rawSoil = average(SOIL_PIN), rawLight = average(PHOTO_PIN);
    soil = agri::readSoilAdc(rawSoil);
    lux = agri::readLightAdc(rawLight);
    Serial.printf("DHT11=%.1f C, %.1f %% | SOIL_RAW=%d (%s%.1f %%) | PHOTO_RAW=%d (%s%.1f lux)\n",
                  temperature, humidity, rawSoil, agri::ESTIMATE_SOIL ? "~" : "", soil,
                  rawLight, agri::ESTIMATE_LIGHT ? "~" : "", lux);
  }

  void append(JsonDocument &event) const {
    // The Spring API accepts finite, nonnegative readings only.
    if (temperature >= 0 && temperature <= 80) event["readings"]["TEMP"] = temperature;
    if (humidity >= 0 && humidity <= 100) event["readings"]["HUMIDITY"] = humidity;
    if (std::isfinite(soil)) event["readings"]["SOIL"] = soil;
    if (std::isfinite(lux)) event["readings"]["LIGHT"] = lux;
  }
};

struct Channel {
  int id, pin, active;
  const char *counter, *commands, *events;
  agri::Key key{};
  agri::Output output;
  uint64_t lastSeq = 0;
  esp_timer_handle_t cutoff = nullptr;

  bool enabled() const { return active != -1; }

  bool begin() {
    // Preload OFF before enabling the output driver. Hardware bias is also required at reset.
    auto gpio = static_cast<gpio_num_t>(pin);
    if (!enabled()) return gpio_set_direction(gpio, GPIO_MODE_INPUT) == ESP_OK;
    if (gpio_set_level(gpio, !active) != ESP_OK ||
        gpio_set_direction(gpio, GPIO_MODE_INPUT_OUTPUT) != ESP_OK || !drive()) return false;
    if (id != agri::PUMP) return true;
    // Independent of the Arduino loop: only ever cut power, never switch it on.
    esp_timer_create_args_t timer{};
    timer.name = "pump-off";
    timer.arg = this;
    timer.callback = [](void *arg) {
      auto *ch = static_cast<Channel *>(arg);
      gpio_set_level(static_cast<gpio_num_t>(ch->pin), !ch->active);
    };
    return esp_timer_create(&timer, &cutoff) == ESP_OK;
  }

  bool drive() {
    if (!enabled()) return false;
    auto gpio = static_cast<gpio_num_t>(pin);
    if (id == agri::PUMP) {
      if (cutoff) esp_timer_stop(cutoff);
      if (output.on && output.runMs > 0 &&
          (!cutoff || esp_timer_start_once(cutoff, output.runMs * 1000ULL) != ESP_OK)) {
        output.stop();
        gpio_set_level(gpio, !active);
        return false;
      }
    }
    const int level = output.on ? active : !active;
    if (gpio_set_level(gpio, level) == ESP_OK) {
      delayMicroseconds(10);
      if (gpio_get_level(gpio) == level) return true;
    }
    output.stop();
    gpio_set_level(gpio, !active);
    Serial.printf("GPIO %d readback failed. OFF requested.\n", pin);
    return false;
  }

  void off() {
    output.stop();
    if (enabled()) drive();
  }

  bool load(nvs_handle_t store, const char *hex) {
    if (!enabled()) return true;
    if (!agri::parseHex(hex, key)) return false;
    auto result = nvs_get_u64(store, counter, &lastSeq);
    return result == ESP_OK || result == ESP_ERR_NVS_NOT_FOUND;
  }

  bool reserve(nvs_handle_t store, uint64_t seq) {
    if (seq <= lastSeq || nvs_set_u64(store, counter, seq) != ESP_OK ||
        nvs_commit(store) != ESP_OK) return false;
    lastSeq = seq;
    return true;
  }
};
