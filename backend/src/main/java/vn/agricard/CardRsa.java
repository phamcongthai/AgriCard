package vn.agricard;

import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Server generates a new challenge for each synchronous request. No client-chosen challenges. */
public final class CardRsa {
  private static final SecureRandom RANDOM = new SecureRandom();

  private CardRsa() {}

  public static byte[] challenge() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    return bytes;
  }

  public static boolean verify(String enrolledKey, byte[] challenge, byte[] signature) {
    if (challenge.length != 32 || signature.length != 256) return false;
    try {
      var key =
          (RSAPublicKey)
              KeyFactory.getInstance("RSA")
                  .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(enrolledKey)));
      if (key.getModulus().bitLength() != 2048) return false;
      Signature verifier = Signature.getInstance("SHA256withRSA");
      verifier.initVerify(key);
      verifier.update(challenge);
      return verifier.verify(signature);
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false;
    }
  }
}
