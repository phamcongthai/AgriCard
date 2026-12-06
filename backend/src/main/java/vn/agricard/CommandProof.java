package vn.agricard;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/** Small, explicit wire formats shared by Android, backend and device simulator. */
public final class CommandProof {
  private CommandProof() {}

  public static String intent(long device, Map<String, Object> body) {
    String action = Objects.toString(body.get("action"), "");
    int duration = Integer.parseInt(Objects.toString(body.getOrDefault("duration", 10)));
    double threshold = Double.parseDouble(Objects.toString(body.getOrDefault("threshold", 30)));
    if (!Double.isFinite(threshold)) throw new IllegalArgumentException("Invalid threshold");
    return "AGRICARD-ACTION-1|"
        + device
        + "|"
        + action
        + "|"
        + duration
        + "|"
        + Double.toString(threshold)
        + "|"
        + Boolean.TRUE.equals(body.get("enabled"));
  }

  public static String sha256(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public static boolean verify(String publicKey, String payload, String signature) {
    try {
      PublicKey key =
          KeyFactory.getInstance("EC")
              .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKey)));
      var verifier = Signature.getInstance("SHA256withECDSA");
      verifier.initVerify(key);
      verifier.update(payload.getBytes(StandardCharsets.UTF_8));
      return verifier.verify(Base64.getDecoder().decode(signature));
    } catch (Exception e) {
      return false;
    }
  }
}
