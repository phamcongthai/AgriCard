package vn.agricard;

import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** Fixed-length (32 bytes only) challenge MAC, matching Java Card AES CBC-MAC. */
public final class CardProof {
  private CardProof() {}

  public static boolean verify(String key, byte[] challenge, String response) {
    if (challenge.length != 32) return false;
    try {
      Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
      cipher.init(
          Cipher.ENCRYPT_MODE,
          new SecretKeySpec(HexFormat.of().parseHex(key), "AES"),
          new IvParameterSpec(new byte[16]));
      byte[] expected = Arrays.copyOfRange(cipher.doFinal(challenge), 16, 32);
      return MessageDigest.isEqual(expected, HexFormat.of().parseHex(response));
    } catch (Exception e) {
      return false;
    }
  }
}
