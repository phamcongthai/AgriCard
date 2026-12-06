package vn.agricard;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Component;

@Component
public class CardGateway {
  private final String root = System.getenv("AGRI_HOME"), tools = System.getenv("SMARTCARD_HOME");

  public synchronized String[] call(
      String operation, String aid, String pin, String extra, String photo) {
    return call(operation, aid, pin, extra, photo, "");
  }

  public synchronized String[] call(
      String operation, String aid, String pin, String extra, String photo, String authKey) {
    try {
      String sim = tools + "/tools/oracle-javacard-26.0";
      Process p =
          new ProcessBuilder(
                  System.getenv("JAVA_HOME")
                      + "/bin/"
                      + (System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java"),
                  "--module-path",
                  sim
                      + "/client/AMService"
                      + java.io.File.pathSeparator
                      + sim
                      + "/client/COMService",
                  "--add-modules",
                  "ALL-MODULE-PATH",
                  "-cp",
                  root + "/bridge/build",
                  "CardWorker",
                  tools,
                  root)
              .redirectError(
                  ProcessBuilder.Redirect.appendTo(Path.of(root, "logs/bridge.err").toFile()))
              .start();
      String line =
          operation
              + ";"
              + aid
              + ";"
              + HexFormat.of().formatHex(pin.getBytes(java.nio.charset.StandardCharsets.US_ASCII))
              + ";"
              + extra
              + ";"
              + photo
              + ";"
              + authKey
              + "\n";
      p.getOutputStream().write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      p.getOutputStream().close();
      var output =
          CompletableFuture.supplyAsync(() -> {
            try {
              return new String(
                  p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) {
              throw new RuntimeException(e);
            }
          });
      if (!p.waitFor(45, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        throw new Api.Fault(503, "Thẻ ảo phản hồi quá thời gian. Vui lòng thử lại.");
      }
      String out = output.get(5, TimeUnit.SECONDS);
      String result =
          out.lines()
              .filter(x -> x.startsWith("OK") || x.startsWith("SW|") || x.startsWith("ERROR|"))
              .reduce((a, b) -> b)
              .orElse("ERROR");
      String[] v = result.split("\\|", -1);
      if (v[0].equals("SW")) {
        int sw = Integer.parseInt(v[1], 16);
        if (sw == 0x6983 || sw == 0x63c0)
          throw new Api.Fault(423, "PIN đã khóa. Liên hệ admin để cấp lại thẻ.");
        if ((sw & 0xfff0) == 0x63c0)
          throw new Api.Fault(401, "PIN không đúng. Còn " + (sw & 15) + " lần thử.");
        throw new Api.Fault(409, "Thẻ từ chối thao tác (SW=" + v[1].toUpperCase() + ").");
      }
      if (!v[0].equals("OK"))
        throw new Api.Fault(
            503, "Không thể giao tiếp thẻ ảo. Kiểm tra Simulator và nhật ký cầu nối.");
      return v;
    } catch (Api.Fault e) {
      throw e;
    } catch (Exception e) {
      throw new Api.Fault(503, "Không kết nối được thẻ ảo.");
    }
  }
}
