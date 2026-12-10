package vn.agricard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.servlet.http.HttpServletRequest;
import java.security.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class SecurityTest {
  @Test
  void signatureCannotAuthorizeChangedPayloadOrDifferentKey() throws Exception {
    var generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(256);
    var pair = generator.generateKeyPair();
    var other = generator.generateKeyPair();
    String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    var signer = Signature.getInstance("SHA256withECDSA");
    signer.initSign(pair.getPrivate());
    signer.update("challenge".getBytes());
    String signature = Base64.getEncoder().encodeToString(signer.sign());
    assertTrue(CommandProof.verify(publicKey, "challenge", signature));
    assertFalse(CommandProof.verify(publicKey, "changed", signature));
    assertFalse(
        CommandProof.verify(
            Base64.getEncoder().encodeToString(other.getPublic().getEncoded()),
            "challenge",
            signature));
    assertFalse(CommandProof.verify("invalid", "challenge", signature));
  }

  @Test
  void commandBindingIncludesEveryActuatorParameter() {
    Map<String, Object> body =
        new HashMap<>(Map.of("action", "ON", "duration", 10, "threshold", 30, "enabled", false));
    String original = CommandProof.intent(1, body);
    assertNotEquals(original, CommandProof.intent(2, body));
    for (var change :
        Map.of("action", "OFF", "duration", 11, "threshold", 31, "enabled", true).entrySet()) {
      var changed = new HashMap<>(body);
      changed.put(change.getKey(), change.getValue());
      assertNotEquals(original, CommandProof.intent(1, changed));
    }
    body.put("threshold", Double.NaN);
    assertThrows(IllegalArgumentException.class, () -> CommandProof.intent(1, body));
  }

  @Test
  void mqttMacDetectsPayloadAndKeyTampering() {
    String key = "01".repeat(32), data = "eyJ2IjoxfQ==";
    String mac = DeviceEnvelope.mac(key, data);
    assertTrue(DeviceEnvelope.valid(key, data, mac));
    assertFalse(DeviceEnvelope.valid(key, data + "A", mac));
    assertFalse(DeviceEnvelope.valid("02".repeat(32), data, mac));
    assertFalse(DeviceEnvelope.valid(key, data, "garbage"));
  }

  @Test
  void consumedKioskNonceIsRejected() {
    var db = mock(JdbcTemplate.class);
    var api =
        new Api(
            db,
            new Vault("01".repeat(32)),
            mock(PlatformTransactionManager.class));
    var r = mock(HttpServletRequest.class);
    var body = Map.<String, Object>of("requestId", "00000000-0000-0000-0000-000000000001");
    var session = new Api.Session(1, 1, "KIOSK");
    when(db.update(anyString(), any(Object[].class))).thenReturn(0);
    var error = assertThrows(Api.Fault.class, () -> api.authorizeCommand(r, session, 1, body));
    assertEquals(409, error.status);
  }
}
