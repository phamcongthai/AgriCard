package vn.agricard;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.web.bind.annotation.*;

/** Android issuer endpoints. The browser may approve a card, but cannot write NFC. */
@RestController
@RequestMapping("/api/admin/nfc")
public class NfcIssuerApi {
  private final Api api;

  public NfcIssuerApi(Api api) {
    this.api = api;
  }

  @GetMapping("/pending")
  Object pending(HttpServletRequest request) {
    api.session(request, "ADMIN");
    return api.db.queryForList("SELECT c.id,c.serial,u.full_name FROM cards c"
        + " JOIN app_users u ON u.id=c.user_id WHERE c.status='PENDING_WRITE'"
        + " AND c.nfc_payload_cipher IS NOT NULL ORDER BY c.id");
  }

  @PostMapping("/{id}/begin")
  Object begin(HttpServletRequest request, @PathVariable long id) {
    api.session(request, "ADMIN");
    var card = api.one("SELECT serial,status,nfc_payload_cipher FROM cards WHERE id=?", id);
    Api.need("PENDING_WRITE".equals(card.get("status")), "Card is not waiting for NFC writing.");
    return Map.of("serial", card.get("serial"),
        "record", api.vault.decrypt(card.get("nfc_payload_cipher").toString()));
  }

  @PostMapping("/{id}/complete")
  synchronized Object complete(HttpServletRequest request, @PathVariable long id,
      @RequestBody Map<String, Object> body) {
    var admin = api.session(request, "ADMIN");
    String uid = Api.s(body, "uid").toUpperCase();
    String record = Api.s(body, "record");
    Api.need(uid.matches("[0-9A-F]{8,20}"), "Invalid NFC UID.");
    var card = api.one("SELECT serial,status,request_id,nfc_payload_cipher FROM cards WHERE id=?", id);
    Api.need("PENDING_WRITE".equals(card.get("status")), "Card is not waiting for NFC writing.");
    String expected = api.vault.decrypt(card.get("nfc_payload_cipher").toString());
    Api.need(MessageDigest.isEqual(record.getBytes(StandardCharsets.US_ASCII),
        expected.getBytes(StandardCharsets.US_ASCII)), "Read-back differs from issued record.");
    // The Android app performs the NDEF write and read-back. The backend cannot attest RF hardware.
    api.tx.executeWithoutResult(t -> {
      api.db.update("UPDATE cards SET status='ACTIVE',nfc_uid=?,nfc_written_at=now() WHERE id=?",
          uid, id);
      api.db.update("UPDATE card_requests SET status='ISSUED',note='',updated_at=now()"
          + " WHERE id=?", card.get("request_id"));
      api.log(admin.user, null, null, "CARD_ISSUE", card.get("serial").toString(), "SUCCESS");
    });
    return Map.of("ok", true, "serial", card.get("serial"));
  }

  @PostMapping("/inspect")
  Object inspect(HttpServletRequest request, @RequestBody Map<String, Object> body) {
    api.session(request, "ADMIN");
    var profile = api.nfc.decode(Api.s(body, "record"));
    var card = api.one("SELECT serial,status,nfc_payload_cipher FROM cards WHERE serial=?",
        Objects.toString(profile.get("s"), ""));
    String expected = api.vault.decrypt(card.get("nfc_payload_cipher").toString());
    Api.need(MessageDigest.isEqual(Api.s(body, "record").getBytes(StandardCharsets.US_ASCII),
        expected.getBytes(StandardCharsets.US_ASCII)), "Card record does not match DB.");
    return Map.of("serial", card.get("serial"), "status", card.get("status"),
        "fullName", profile.get("n"), "dob", profile.get("d"), "cccd", profile.get("c"),
        "source", "Physical NTAG215 NDEF read");
  }
}
