package vn.agricard;

/**
 * Abstraction for communicating with physical farm hardware (ESP32) via a message broker.
 */
public interface HardwareGateway {
  boolean isConnected();

  String getLastActiveDeviceId();

  String getDeviceIdForArea(long areaId);

  boolean isAreaBound(long areaId);

  void sendPumpCommand(String deviceId, boolean turnOn);

  void sendIrrigateCommand(String deviceId, int durationSeconds);

  void sendLightCommand(String deviceId, boolean turnOn);

  void updateAutoModeConfig(
      String deviceId, boolean enabled, double threshold, int duration, int cooldown);

  void updateLightConfig(String deviceId, boolean enabled, int threshold);
}
