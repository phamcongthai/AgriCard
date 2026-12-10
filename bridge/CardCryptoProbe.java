import com.oracle.smartcardio.socket.SocketCardTerminalProvider;
import java.net.*;
import java.security.*;
import java.util.*;
import javax.smartcardio.*;

/** Direct APDU regression against a disposable simulator, never employee cards. */
public final class CardCryptoProbe {
  static void check(boolean ok, String name) {
    if (!ok) throw new AssertionError(name);
    System.out.println("PASS " + name);
  }

  static void sw(Card c, int ins, int offset, byte[] data, boolean read, int expected)
      throws Exception {
    sw(c, ins, offset, data, read, expected,
        "SW " + Integer.toHexString(expected) + " INS " + Integer.toHexString(ins));
  }

  static void sw(Card c, int ins, int offset, byte[] data, boolean read, int expected, String name)
      throws Exception {
    try {
      CardWorker.send(c, ins, offset, data, read);
      throw new AssertionError(name + ": read or command unexpectedly succeeded");
    } catch (CardWorker.SW e) {
      if (e.value != expected)
        throw new AssertionError(name + ": unexpected SW " + Integer.toHexString(e.value));
      System.out.println("PASS " + name);
    }
  }

  static void gcmFault(Card c, byte[] profile, int tailLength, String name) throws Exception {
    byte[] prefix = Arrays.copyOf(profile, 400);
    CardWorker.write(c, 0x30, prefix);
    if (!Arrays.equals(prefix, CardWorker.read(c, 0x40, 400)))
      throw new AssertionError(name + ": original profile did not roundtrip");
    byte[] first = CardWorker.send(c, 0x42, 0, null, true);
    byte[] second = CardWorker.send(c, 0x42, 200, null, true);

    // In the fixture CAP the length of this final write selects a single storage fault.
    CardWorker.send(c, 0x30, 400, Arrays.copyOfRange(profile, 400, 400 + tailLength), false);
    switch (tailLength) {
      case 1 -> first[12] ^= 1;
      case 2 -> first[212] ^= 1;
      case 3 -> {
        byte[] originalFirst = first;
        first = second;
        second = originalFirst;
      }
      default -> throw new IllegalArgumentException("Unknown GCM fixture");
    }
    if (!Arrays.equals(first, CardWorker.send(c, 0x42, 0, null, true))
        || !Arrays.equals(second, CardWorker.send(c, 0x42, 200, null, true)))
      throw new AssertionError(name + ": stored records did not match the expected fault");
    sw(c, 0x40, 0, null, true, 0x6982, name + " (SW 6982)");
  }

  public static void main(String[] args) throws Exception {
    Security.addProvider(new SocketCardTerminalProvider());
    var tf =
        TerminalFactory.getInstance(
            "SocketCardTerminalFactoryType",
            List.of(new InetSocketAddress("127.0.0.1", Integer.parseInt(args[0]))),
            "SocketCardTerminalProvider");
    Card c = tf.terminals().list().get(0).connect("*");
    try {
      CardWorker.select(c, args[1]);
      sw(c, 0x40, 0, null, true, 0x6982);
      sw(c, 0x42, 0, null, true, 0x6982);
      sw(c, 0x62, 0, new byte[31], true, 0x6700);
      var key = CardWorker.publicKey(c);
      byte[] challenge = new byte[32];
      new SecureRandom().nextBytes(challenge);
      byte[] proof = CardWorker.send(c, 0x62, 0, challenge, true);
      var verifier = Signature.getInstance("SHA256withRSA");
      verifier.initVerify(key);
      verifier.update(challenge);
      check(verifier.verify(proof), "actual applet RSA proof before PIN");
      challenge[0] ^= 1;
      verifier.initVerify(key);
      verifier.update(challenge);
      check(!verifier.verify(proof), "old proof rejects new challenge");
      var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      verifier.initVerify(generator.generateKeyPair().getPublic());
      challenge[0] ^= 1;
      verifier.update(challenge);
      check(!verifier.verify(proof), "another card public key rejected");
      CardWorker.send(c, 0x20, 0, "123456".getBytes(), false);
      byte[] profile = new byte[512], image = new byte[12288];
      new SecureRandom().nextBytes(profile);
      new SecureRandom().nextBytes(image);
      CardWorker.write(c, 0x30, profile);
      CardWorker.write(c, 0x31, image);
      check(Arrays.equals(profile, CardWorker.read(c, 0x40, 512)), "512-byte profile roundtrip");
      check(Arrays.equals(image, CardWorker.read(c, 0x41, 12288)), "12288-byte image roundtrip");
      byte[] first = CardWorker.send(c, 0x42, 0, null, true);
      check(
          first.length == 228
              && !Arrays.equals(Arrays.copyOfRange(first, 12, 212), Arrays.copyOf(profile, 200)),
          "persistent record contains ciphertext");
      CardWorker.write(c, 0x30, profile);
      check(
          !Arrays.equals(first, CardWorker.send(c, 0x42, 0, null, true)),
          "same data rewritten with fresh nonce");
      sw(c, 0x30, 1, new byte[1], false, 0x6a86);
      sw(c, 0x30, 400, new byte[113], false, 0x6a86);
      sw(c, 0x40, 600, null, true, 0x6a86);
      CardWorker.select(c, args[1]);
      sw(c, 0x40, 0, null, true, 0x6982);
      CardWorker.send(c, 0x20, 0, "123456".getBytes(), false);
      check(
          Arrays.equals(profile, CardWorker.read(c, 0x40, 512)),
          "data persists after deselect/reselect");
      if (args.length > 2 && args[2].equals("tamper-fixture")) {
        gcmFault(c, profile, 1, "GCM rejects modified ciphertext");
        gcmFault(c, profile, 2, "GCM rejects modified tag");
        gcmFault(c, profile, 3, "GCM rejects swapped profile records");
      } else {
        sw(c, 0x7f, 0, new byte[] {12}, false, 0x6d00);
      }
      CardWorker.select(c, args[1]);
      sw(c, 0x20, 0, "000000".getBytes(), false, 0x63c2);
      sw(c, 0x20, 0, "000000".getBytes(), false, 0x63c1);
      sw(c, 0x20, 0, "000000".getBytes(), false, 0x63c0);
      sw(c, 0x20, 0, "123456".getBytes(), false, 0x6983);
    } finally {
      c.disconnect(true);
    }
  }
}
