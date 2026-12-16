#pragma once

#include <algorithm>
#include "BoardConfig.h"
#include "Protocol.h"

namespace agri {
// The old sketch used inverted ADC counts for the soil and photoresistor.
// Keep those estimates for display only until this board is calibrated.
constexpr bool ESTIMATE_SOIL = USE_LEGACY_ESTIMATES && SOIL_DRY == -1 && SOIL_WET == -1;
constexpr bool ESTIMATE_LIGHT = USE_LEGACY_ESTIMATES && PHOTO_A == -1 && PHOTO_B == -1 &&
                                LUX_A == -1 && LUX_B == -1;
inline float legacyFraction(int raw) {
  return raw > 0 && raw < 4095 ? (4095 - raw) / 4095.f : NAN;
}

// Use the actual dry/wet values, including probes whose output falls as moisture rises.
inline float soilPercent(int raw, int dry, int wet) {
  if (dry <= 0 || wet <= 0 || dry >= 4095 || wet >= 4095 || std::abs(dry - wet) < 100 ||
      raw <= 0 || raw >= 4095 || raw < std::min(dry, wet) - 100 ||
      raw > std::max(dry, wet) + 100) return NAN;
  return std::fmax(0.f, std::fmin(100.f, 100.f * (raw - dry) / (wet - dry)));
}

inline float luxEstimate(int raw, int a, float luxA, int b, float luxB) {
  if (a <= 0 || a >= 4095 || b <= 0 || b >= 4095 || std::abs(a-b) < 100 ||
      luxA < 0 || luxB < 0 || luxA > 100000 || luxB > 100000 || luxA == luxB ||
      raw < std::min(a,b) || raw > std::max(a,b)) return NAN;
  return luxA + (luxB - luxA) * (raw - a) / (b - a);
}

inline float readSoilAdc(int raw) {
  return ESTIMATE_SOIL ? 100.f * legacyFraction(raw) : soilPercent(raw, SOIL_DRY, SOIL_WET);
}

inline float readLightAdc(int raw) {
  return ESTIMATE_LIGHT ? 10000.f * std::pow(legacyFraction(raw), 1.5f)
                        : luxEstimate(raw, PHOTO_A, LUX_A, PHOTO_B, LUX_B);
}

struct Output {
  bool on = false;
  bool automatic = false;
  bool dryCycleDone = false;
  double threshold = 30;
  int duration = 10;
  uint32_t started = 0;
  uint32_t runMs = 0;

  void stop() {
    on = false;
    automatic = false;
    dryCycleDone = false;
    runMs = 0;
  }

  void start(uint32_t now, int seconds) {
    started = now;
    runMs = seconds * 1000u;
    on = true;
  }

  // One timed pulse per dry period. A continuously dry probe cannot retrigger.
  void tick(uint32_t now, float soil) {
    if (on && runMs > 0 && now - started >= runMs) {
      on = false;
      runMs = 0;
    }
    if (!automatic) return;
    if (!std::isfinite(soil)) {
      stop();
    } else if (soil >= threshold) {
      on = false;
      if (soil >= std::min(100., threshold + 3.)) dryCycleDone = false;
    } else if (!dryCycleDone) {
      start(now, duration);
      dryCycleDone = true;
    }
  }

  bool apply(int device, const Command &cmd, uint32_t now, float soil, bool allowAuto) {
    if (cmd.action == Action::Off || (cmd.action == Action::Auto && !cmd.enabled)) {
      stop();
      return true;
    }
    if (device == LAMP) {
      if (cmd.action != Action::On) return false;
      on = true;
      return true;
    }
    if (on || (cmd.action != Action::On && cmd.duration > PUMP_MAX_SECONDS)) return false;
    if (cmd.action == Action::Auto) {
      if (!allowAuto || !std::isfinite(soil) || automatic) return false;
      automatic = true;
      threshold = cmd.threshold;
      duration = cmd.duration;
      tick(now, soil);
    } else if (cmd.action == Action::On) {
      stop();
      on = true;
    } else {
      stop();
      duration = cmd.duration;
      start(now, duration);
    }
    return true;
  }
};
}  // namespace agri
