package vn.agricard.card;

import javacard.framework.*;
import javacard.security.*;

/** Persistent identity, JPEG bytes and OwnerPIN. Each installed instance is one virtual card. */
public final class EmployeeApplet extends Applet {
  private final OwnerPIN pin = new OwnerPIN((byte) 3, (byte) 8);
  private final byte[] info = new byte[512];
  private final byte[] image = new byte[12288];
  private final byte[] input =
      JCSystem.makeTransientByteArray((short) 240, JCSystem.CLEAR_ON_DESELECT);
  private short infoLen, imageLen;
  private boolean ready;
  private final AESKey authKey =
      (AESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_AES, KeyBuilder.LENGTH_AES_128, false);
  private final Signature proof = Signature.getInstance(Signature.ALG_AES_MAC_128_NOPAD, false);
  private boolean authReady;

  private EmployeeApplet() {}

  public static void install(byte[] b, short o, byte n) {
    new EmployeeApplet().register(b, (short) (o + 1), b[o]);
  }

  public void deselect() {
    pin.reset();
  }

  private short receive(APDU a) {
    short n = a.setIncomingAndReceive(), total = a.getIncomingLength(), copied = 0;
    if (total > 240) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
    while (copied < total) {
      if (n <= 0 || n > total - copied) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
      Util.arrayCopyNonAtomic(a.getBuffer(), a.getOffsetCdata(), input, copied, n);
      copied += n;
      if (copied < total) n = a.receiveBytes(a.getOffsetCdata());
    }
    return total;
  }

  private void require() {
    if (!ready || !pin.isValidated())
      ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
  }

  public void process(APDU a) {
    if (selectingApplet()) return;
    byte[] b = a.getBuffer();
    if (b[0] != (byte) 0x80) ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
    byte ins = b[1];
    short offset = (short) (((b[2] & 255) << 8) | (b[3] & 255));
    short n;
    switch (ins) {
      case 0x11: // provision independent per-card key once, after PIN authentication
        require();
        if (authReady) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        n = receive(a);
        if (n != 16) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        authKey.setKey(input, (short) 0);
        authReady = true;
        break;
      case 0x60: // fixed 32-byte random challenge; CBC-MAC is used ONLY at this fixed length
        require();
        if (!authReady) ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        n = receive(a);
        if (n != 32) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        proof.init(authKey, Signature.MODE_SIGN);
        proof.sign(input, (short) 0, (short) 32, b, (short) 0);
        a.setOutgoingAndSend((short) 0, (short) 16);
        break;
      case 0x10: // initialize PIN once, then authenticated profile/image writes
        if (ready) ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        n = receive(a);
        if (n < 4 || n > 8) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        pin.update(input, (short) 0, (byte) n);
        ready = true;
        break;
      case 0x20:
        n = receive(a);
        if (pin.getTriesRemaining() == 0) ISOException.throwIt((short) 0x6983);
        if (!ready || n < 4 || n > 8) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        if (!pin.check(input, (short) 0, (byte) n))
          ISOException.throwIt((short) (0x63C0 | pin.getTriesRemaining()));
        break;
      case 0x21: // old-length, old PIN, new PIN
        n = receive(a);
        if (n < 9) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        byte old = input[0];
        short fresh = (short) (n - 1 - old);
        if (old < 4 || old > 8 || fresh < 4 || fresh > 8)
          ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        if (pin.getTriesRemaining() == 0) ISOException.throwIt((short) 0x6983);
        if (!pin.check(input, (short) 1, old))
          ISOException.throwIt((short) (0x63C0 | pin.getTriesRemaining()));
        pin.update(input, (short) (1 + old), (byte) fresh);
        break;
      case 0x30:
      case 0x31: // chunk writes, PIN verified
        require();
        n = receive(a);
        byte[] dest = ins == 0x30 ? info : image;
        if (offset < 0 || offset + n > dest.length) ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        JCSystem.beginTransaction();
        Util.arrayCopy(input, (short) 0, dest, offset, n);
        if (ins == 0x30) infoLen = (short) (offset + n);
        else imageLen = (short) (offset + n);
        JCSystem.commitTransaction();
        break;
      case 0x40:
      case 0x41:
        require();
        byte[] src = ins == 0x40 ? info : image;
        short length = ins == 0x40 ? infoLen : imageLen;
        if (offset < 0 || offset > length) ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        short count = (short) (length - offset);
        if (count > 220) count = 220;
        a.setOutgoing();
        a.setOutgoingLength(count);
        if (count > 0) a.sendBytesLong(src, offset, count);
        break;
      case 0x50:
        b[0] = (byte) (ready ? 1 : 0);
        b[1] = pin.getTriesRemaining();
        b[2] = (byte) (pin.isValidated() ? 1 : 0);
        Util.setShort(b, (short) 3, infoLen);
        Util.setShort(b, (short) 5, imageLen);
        a.setOutgoingAndSend((short) 0, (short) 7);
        break;
      default:
        ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
    }
  }
}
