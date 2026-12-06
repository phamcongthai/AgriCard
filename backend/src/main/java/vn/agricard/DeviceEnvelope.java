package vn.agricard;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Authenticate exact base64 payload bytes; never depend on JSON property order. */
public final class DeviceEnvelope {
  private DeviceEnvelope() {}

  public static String mac(String hexKey, String payload) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(HexFormat.of().parseHex(hexKey), "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public static boolean valid(String key, String payload, String signature) {
    try {
      return MessageDigest.isEqual(
          HexFormat.of().parseHex(mac(key, payload)), HexFormat.of().parseHex(signature));
    } catch (Exception e) {
      return false;
    }
  }
}
