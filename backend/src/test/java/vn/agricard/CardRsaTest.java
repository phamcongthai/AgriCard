package vn.agricard;

import static org.junit.jupiter.api.Assertions.*;

import java.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class CardRsaTest {
  KeyPair pair() throws Exception {
    var g = KeyPairGenerator.getInstance("RSA");
    g.initialize(2048);
    return g.generateKeyPair();
  }

  String pub(KeyPair p) {
    return Base64.getEncoder().encodeToString(p.getPublic().getEncoded());
  }

  byte[] sign(KeyPair p, byte[] challenge) throws Exception {
    var s = Signature.getInstance("SHA256withRSA");
    s.initSign(p.getPrivate());
    s.update(challenge);
    return s.sign();
  }

  @Test
  void acceptsValidProofAndRejectsReplayForNewChallenge() throws Exception {
    var p = pair();
    byte[] a = CardRsa.challenge(), b = CardRsa.challenge(), proof = sign(p, a);
    assertTrue(CardRsa.verify(pub(p), a, proof));
    assertFalse(Arrays.equals(a, b));
    assertFalse(CardRsa.verify(pub(p), b, proof));
  }

  @Test
  void rejectsAnotherCardAndAlteredSignature() throws Exception {
    var p = pair();
    byte[] a = CardRsa.challenge(), proof = sign(p, a);
    assertFalse(CardRsa.verify(pub(pair()), a, proof));
    proof[0] ^= 1;
    assertFalse(CardRsa.verify(pub(p), a, proof));
  }

  @Test
  void rejectsMalformedAndWrongLengthInputs() {
    assertFalse(CardRsa.verify("broken", new byte[32], new byte[256]));
    assertFalse(CardRsa.verify("", new byte[31], new byte[256]));
    assertFalse(CardRsa.verify("", new byte[32], new byte[255]));
  }
}
