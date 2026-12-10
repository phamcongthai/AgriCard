package vn.agricard;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class NfcPayloadTest {
  private final NfcPayload codec = new NfcPayload("01".repeat(32));

  @Test
  void encryptedEmployeeRecordFitsTagAndRoundTrips() {
    String token = NfcPayload.randomToken();
    String record = codec.encode("AG-12345678", 42, "Nguyen Van An", "2001-02-03",
        "012345678901", token);
    assertTrue(record.startsWith("AGC1."));
    assertTrue(record.length() < 450);
    assertFalse(record.contains("Nguyen"));
    assertFalse(record.contains("012345678901"));
    var decoded = codec.decode(record);
    assertEquals("Nguyen Van An", decoded.get("n"));
    assertEquals("012345678901", decoded.get("c"));
    assertEquals(token, decoded.get("t"));
    assertNotEquals(record, codec.encode("AG-12345678", 42, "Nguyen Van An",
        "2001-02-03", "012345678901", token));
  }

  @Test
  void tamperedRecordAndWrongKeyAreRejected() {
    String record = codec.encode("AG-12345678", 42, "A", "2001-02-03", "012345678901",
        NfcPayload.randomToken());
    char replacement = record.charAt(record.length() - 3) == 'A' ? 'B' : 'A';
    String altered = record.substring(0, record.length() - 3) + replacement
        + record.substring(record.length() - 2);
    assertThrows(Api.Fault.class, () -> codec.decode(altered));
    assertThrows(Api.Fault.class, () -> new NfcPayload("02".repeat(32)).decode(record));
  }

  @Test
  void tagCapacityIsCheckedBeforeIssuance() {
    assertThrows(Api.Fault.class, () -> codec.encode("AG-12345678", 42,
        "A".repeat(500), "2001-02-03", "012345678901", NfcPayload.randomToken()));
  }
}
