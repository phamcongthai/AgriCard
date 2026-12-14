#pragma once

#include <Arduino.h>
#include <DHT.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include <nvs.h>
#include "Control.h"

struct Sensors {
  DHT dht{DHT_PIN, DHT11};
  float temperature = NAN, humidity = NAN, soil = NAN, lux = NAN;
  uint32_t lastSample = 0;

  void begin() {
    dht.begin();
    analogReadResolution(12);
    analogSetPinAttenuation(SOIL_PIN, ADC_11db);
    analogSetPinAttenuation(PHOTO_PIN, ADC_11db);
  }

  int average(int pin) {
    int sum = 0;
    for (int i = 0; i < 16; ++i) sum += analogRead(pin);
    return sum / 16;
  }

  void poll(uint32_t now) {
    if (now - lastSample < 2500) return;
    lastSample = now;
    humidity = dht.readHumidity();
    temperature = dht.readTemperature();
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
      if (!output.on && cutoff) esp_timer_stop(cutoff);
      if (output.on && (!cutoff || esp_timer_start_once(cutoff, output.runMs * 1000ULL) != ESP_OK)) {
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
