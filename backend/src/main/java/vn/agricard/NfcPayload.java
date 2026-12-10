package vn.agricard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A small encrypted NDEF text record. It protects privacy, not against copying a tag. */
@Component
public class NfcPayload {
  private static final byte[] AAD = "AgriCard/NTAG215/v1".getBytes(StandardCharsets.US_ASCII);
  private static final SecureRandom RANDOM = new SecureRandom();
  private final SecretKeySpec key;
  private final ObjectMapper json = new ObjectMapper();

  public NfcPayload(@Value("${AGRI_NFC_KEY}") String hexKey) {
    byte[] bytes = HexFormat.of().parseHex(hexKey);
    if (bytes.length != 32) throw new IllegalArgumentException("AGRI_NFC_KEY must be 32 bytes");
    key = new SecretKeySpec(bytes, "AES");
  }

  public static String randomToken() {
    byte[] bytes = new byte[24];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  public static String hash(String value) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public String encode(String serial, long userId, String name, String dob, String cccd, String token) {
    try {
      byte[] iv = new byte[12];
      RANDOM.nextBytes(iv);
      byte[] plain = json.writeValueAsBytes(Map.of("s", serial, "u", userId,
          "n", name, "d", dob, "c", cccd, "t", token));
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
      cipher.updateAAD(AAD);
      byte[] ciphertext = cipher.doFinal(plain);
      byte[] packed = new byte[iv.length + ciphertext.length];
      System.arraycopy(iv, 0, packed, 0, iv.length);
      System.arraycopy(ciphertext, 0, packed, iv.length, ciphertext.length);
      String record = "AGC1." + Base64.getUrlEncoder().withoutPadding().encodeToString(packed);
      // NTAG215 offers 504 user bytes. Leave room for NDEF/TLV headers and future tag metadata.
      if (record.getBytes(StandardCharsets.US_ASCII).length > 450)
        throw new Api.Fault(400, "Ho so vuot qua dung luong NTAG215.");
      return record;
    } catch (Api.Fault e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("NFC record encryption failed", e);
    }
  }

  @SuppressWarnings("unchecked")
  public Map<String, Object> decode(String record) {
    try {
      if (record == null || !record.startsWith("AGC1.") || record.length() > 450)
        throw new IllegalArgumentException();
      byte[] packed = Base64.getUrlDecoder().decode(record.substring(5));
      if (packed.length < 29) throw new IllegalArgumentException();
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key,
          new GCMParameterSpec(128, java.util.Arrays.copyOfRange(packed, 0, 12)));
      cipher.updateAAD(AAD);
      return json.readValue(cipher.doFinal(packed, 12, packed.length - 12), Map.class);
    } catch (Exception e) {
      throw new Api.Fault(401, "The NFC record is invalid or has been modified.");
    }
  }
}
