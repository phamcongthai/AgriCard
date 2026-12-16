#include "../AgriCardA/Control.h"
#include <cassert>
#include <iostream>

using namespace agri;

int main() {
  Key key, wrong;
  assert(parseHex("0101010101010101010101010101010101010101010101010101010101010101", key));
  assert(parseHex("0202020202020202020202020202020202020202020202020202020202020202", wrong));
  assert(!parseHex("KHOA_1", wrong));

  // Produced with security/device-simulator/protocol.py:encode, independent of mbedTLS.
  std::string wire = R"({"payload": "eyJ2IjoxLCJpZCI6IjQyIiwic2VxIjoyLCJkZXZpY2UiOjEsImFyZWEiOjEsImFjdGlvbiI6IklSUklHQVRFIiwiZHVyYXRpb24iOjMsInRocmVzaG9sZCI6MzAuMCwiZW5hYmxlZCI6ZmFsc2UsImV4cGlyZXMiOjExNX0=", "mac": "71c751e83ad97b443ea6d5e5681d174dba7626a90b56d6ea7a2390835f21a500"})";
  Command cmd{};
  auto valid = [&](const Key &k, int device, int seq, int time) {
    return decode(k, wire.data(), wire.size(), device, seq, time, cmd);
  };
  assert(!valid(wrong, PUMP, 0, 100));
  assert(!valid(key, LAMP, 0, 100));
  assert(!valid(key, PUMP, 2, 100));
  assert(!valid(key, PUMP, 0, 115));
  assert(!valid(key, PUMP, 0, 84));
  assert(valid(key, PUMP, 1, 100));
  assert(cmd.seq == 2 && !strcmp(cmd.id, "42") && cmd.action == Action::Irrigate);
  Output pump;
  assert(pump.apply(PUMP, cmd, UINT32_MAX - 999, NAN, false));
  assert(!pump.apply(PUMP, cmd, UINT32_MAX - 1, NAN, false));
  pump.tick(1999, NAN);
  assert(pump.on);
  pump.tick(2000, NAN);
  assert(!pump.on);
  cmd.duration = PUMP_MAX_SECONDS + 1;
  assert(!pump.apply(PUMP, cmd, 0, 15, false) && !pump.on);
  cmd.duration = 2;
  cmd.action = Action::Auto;
  cmd.enabled = true;
  assert(!pump.apply(PUMP, cmd, 0, 15, false));
  assert(!pump.apply(PUMP, cmd, 0, NAN, true));
  assert(pump.apply(PUMP, cmd, 0, 15, true) && pump.on);
  pump.tick(2100, 12);
  pump.tick(4500, 12);
  assert(!pump.on);
  pump.tick(5000, 35);
  pump.tick(6000, 25);
  assert(pump.on);
  pump.tick(6100, NAN);
  assert(!pump.on && !pump.automatic);

  assert(std::isnan(soilPercent(1800, -1, -1)));
  assert(std::isnan(soilPercent(0, 3000, 900)));
  assert(soilPercent(2000, 3000, 1000) == 50);
  assert(soilPercent(2000, 1000, 3000) == 50);
  assert(std::isnan(luxEstimate(1300, -1, -1, -1, -1)));
  assert(luxEstimate(1500, 2000, 10, 1000, 50) == 30);
  assert(std::isnan(luxEstimate(2100, 2000, 10, 1000, 50)));
  assert(std::isnan(legacyFraction(0)) && std::isnan(legacyFraction(4095)));
  if (ESTIMATE_SOIL) {
    assert(std::abs(readSoilAdc(2048) - 50.f) < 0.1f);
    assert(readSoilAdc(3050) < readSoilAdc(1100));
  }
  if (ESTIMATE_LIGHT) {
    assert(std::abs(readLightAdc(2048) - 3534.f) < 2.f);
    assert(readLightAdc(3100) < readLightAdc(1200));
  }

  JsonDocument doc;
  assert(!deserializeJson(doc, R"({"v":1,"id":"43","seq":1,"device":2,"area":1,"action":"ON","duration":10,"threshold":30,"enabled":false,"expires":110})"));
  assert(encode(wrong, doc, wire));
  assert(valid(wrong, LAMP, 0, 100));
  Output lamp;
  assert(lamp.apply(LAMP, cmd, 0, NAN, false) && lamp.on);
  // Manual ON keeps pump running continuously until OFF; timed IRRIGATE runs for cmd.duration (up to 300s).
  Output secondPump;
  assert(secondPump.apply(PUMP, cmd, 100, NAN, false) && secondPump.on && secondPump.runMs == 0);
  assert(!secondPump.apply(PUMP, cmd, 900, NAN, false));
  secondPump.tick(100 + PUMP_MAX_SECONDS * 1000, NAN);
  assert(secondPump.on && lamp.on);
  Command stopCmd = cmd;
  stopCmd.action = Action::Off;
  assert(secondPump.apply(PUMP, stopCmd, 1000, NAN, false) && !secondPump.on);
  Command timedCmd = cmd;
  timedCmd.action = Action::Irrigate;
  timedCmd.duration = 60;
  assert(secondPump.apply(PUMP, timedCmd, 2000, NAN, false) && secondPump.on && secondPump.runMs == 60000);
  secondPump.tick(61999, NAN);
  assert(secondPump.on);
  secondPump.tick(62000, NAN);
  assert(!secondPump.on);
  doc["action"] = "OFF";
  doc["seq"] = 2;
  assert(encode(wrong, doc, wire) && valid(wrong, LAMP, 1, 100));
  assert(lamp.apply(LAMP, cmd, 100, NAN, false) && !lamp.on);
  assert(!valid(wrong, LAMP, 2, 100));
  doc["action"] = "IRRIGATE";
  assert(encode(wrong, doc, wire) && !valid(wrong, LAMP, 0, 100));
  doc["action"] = "AUTO";
  assert(encode(wrong, doc, wire) && !valid(wrong, LAMP, 0, 100));
  doc["action"] = "OFF";
  doc["area"] = 2;
  assert(encode(wrong, doc, wire) && !valid(wrong, LAMP, 0, 100));
  doc["area"] = 1;
  doc["enabled"] = "false";
  assert(encode(wrong, doc, wire) && !valid(wrong, LAMP, 0, 100));
  doc["enabled"] = false;
  doc["device"] = true;
  assert(encode(wrong, doc, wire) && !valid(wrong, PUMP, 0, 100));
  doc["device"] = 2;
  assert(encode(wrong, doc, wire) && valid(wrong, LAMP, 0, 100));
  wire[14] ^= 1;
  assert(!valid(wrong, LAMP, 0, 100));
  JsonDocument event;
  event["device"] = 2;
  event["commandId"] = "43";
  event["accepted"] = true;
  assert(encode(wrong, event, wire));
  std::cout << wire << std::endl;
}
