import com.oracle.javacard.ams.*;
import com.oracle.javacard.ams.config.CAPFile;
import com.oracle.smartcardio.socket.SocketCardTerminalProvider;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.Security;
import java.util.*;
import javax.smartcardio.*;

/** Local process boundary. Sensitive arguments go through stdin, never command line/logs. */
public class CardWorker {
  static final HexFormat H = HexFormat.of();
  static final String PKG = "aid:F04147524902", CLASS = "aid:F0414752490201";

  static class SW extends Exception {
    int value;

    SW(int n) {
      value = n;
    }
  }

  static byte[] send(Card c, int ins, int offset, byte[] data, boolean read) throws Exception {
    CommandAPDU cmd =
        read
            ? new CommandAPDU(0x80, ins, offset >> 8, offset & 255, 256)
            : new CommandAPDU(0x80, ins, offset >> 8, offset & 255, data);
    ResponseAPDU resp = c.getBasicChannel().transmit(cmd);
    if (resp.getSW() != 0x9000) throw new SW(resp.getSW());
    return resp.getData();
  }

  static void select(Card c, String aid) throws Exception {
    ResponseAPDU resp =
        c.getBasicChannel().transmit(new CommandAPDU(0, 0xA4, 4, 0, H.parseHex(aid), 256));
    if (resp.getSW() != 0x9000) throw new SW(resp.getSW());
  }

  static byte[] read(Card c, int ins, int len) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (int i = 0; i < len; i += 220) out.write(send(c, ins, i, null, true));
    return out.toByteArray();
  }

  static void write(Card c, int ins, byte[] data) throws Exception {
    for (int i = 0; i < data.length; i += 200)
      send(c, ins, i, Arrays.copyOfRange(data, i, Math.min(i + 200, data.length)), false);
  }

  public static void main(String[] args) {
    Card card = null;
    try {
      String[] p = new BufferedReader(new InputStreamReader(System.in)).readLine().split(";", -1);
      Security.addProvider(new SocketCardTerminalProvider());
      var tf =
          TerminalFactory.getInstance(
              "SocketCardTerminalFactoryType",
              List.of(
                  new InetSocketAddress(
                      System.getenv().getOrDefault("AGRI_SIMULATOR_HOST", "127.0.0.1"),
                      Integer.parseInt(
                          System.getenv().getOrDefault("AGRI_SIMULATOR_PORT", "9085")))),
              "SocketCardTerminalProvider");
      card = tf.terminals().list().get(0).connect("*");
      if (p[0].equals("PROVISION")) {
        Properties keys = new Properties();
        try (var in =
            Files.newBufferedReader(Path.of(args[0], "config/oracle-client.properties"))) {
          keys.load(in);
        }
        var service = AMServiceFactory.getInstance("GP2.2");
        service.setProperties(keys);
        CAPFile cap =
            CAPFile.from(
                Path.of(args[1], "card/build/cap/vn/agricard/card/javacard/card.cap").toFile());
        try {
          service
              .openSession("aid:A000000151000000")
              .load(PKG, cap.getBytes())
              .close()
              .run(card.getBasicChannel());
        } catch (Exception alreadyLoaded) {
          /* Install below validates that a usable package exists. */
        }
        service
            .openSession("aid:A000000151000000")
            .install(PKG, CLASS, "aid:" + p[1])
            .close()
            .run(card.getBasicChannel());
        select(card, p[1]);
        send(card, 0x10, 0, H.parseHex(p[2]), false);
        send(card, 0x20, 0, H.parseHex(p[2]), false);
        send(card, 0x11, 0, H.parseHex(p[5]), false);
        write(card, 0x30, H.parseHex(p[3]));
        write(card, 0x31, H.parseHex(p[4]));
        byte[] status = send(card, 0x50, 0, null, true);
        byte[] info = read(card, 0x40, ((status[3] & 255) << 8) | (status[4] & 255));
        byte[] image = read(card, 0x41, ((status[5] & 255) << 8) | (status[6] & 255));
        if (!Arrays.equals(info, H.parseHex(p[3])) || !Arrays.equals(image, H.parseHex(p[4])))
          throw new Exception("Readback mismatch");
        System.out.println("OK|" + H.formatHex(info) + "|" + H.formatHex(image));
      } else {
        select(card, p[1]);
        if (p[0].equals("PHOTO")) {
          send(card, 0x20, 0, H.parseHex(p[2]), false);
          byte[] expected = H.parseHex(p[4]);
          write(card, 0x31, expected);
          byte[] st = send(card, 0x50, 0, null, true);
          byte[] actual = read(card, 0x41, ((st[5] & 255) << 8) | (st[6] & 255));
          if (!Arrays.equals(expected, actual)) throw new Exception("Photo readback mismatch");
          System.out.println("OK|" + H.formatHex(actual));
        } else if (p[0].equals("CHANGE")) {
          byte[] old = H.parseHex(p[2]),
              fresh = H.parseHex(p[3]),
              payload = new byte[1 + old.length + fresh.length];
          payload[0] = (byte) old.length;
          System.arraycopy(old, 0, payload, 1, old.length);
          System.arraycopy(fresh, 0, payload, 1 + old.length, fresh.length);
          send(card, 0x21, 0, payload, false);
          System.out.println("OK");
        } else {
          send(card, 0x20, 0, H.parseHex(p[2]), false);
          byte[] st = send(card, 0x50, 0, null, true);
          byte[] info = read(card, 0x40, ((st[3] & 255) << 8) | (st[4] & 255));
          byte[] image =
              p[0].equals("READ")
                  ? read(card, 0x41, ((st[5] & 255) << 8) | (st[6] & 255))
                  : p[0].equals("PROVE")
                      ? send(card, 0x60, 0, H.parseHex(p[3]), false)
                      : new byte[0];
          System.out.println("OK|" + H.formatHex(info) + "|" + H.formatHex(image));
        }
      }
    } catch (SW e) {
      System.out.println("SW|" + Integer.toHexString(e.value));
    } catch (Exception e) {
      System.out.println("ERROR|" + e.getClass().getSimpleName());
      System.exit(2);
    } finally {
      if (card != null)
        try {
          card.disconnect(true);
        } catch (Exception ignored) {
        }
    }
  }
}
