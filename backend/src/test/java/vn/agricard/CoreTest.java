package vn.agricard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class CoreTest {
  Vault vault() {
    return new Vault("01".repeat(32));
  }

  @Test
  void encryptedPinPreservesZerosAndUsesIndependentNonce() {
    Vault v = vault();
    String a = v.encrypt("000123"), b = v.encrypt("000123");
    assertEquals("000123", v.decrypt(a));
    assertNotEquals(a, b);
    assertFalse(a.contains("000123"));
  }

  @Test
  void alteredCiphertextIsRejected() {
    Vault v = vault();
    String[] parts = v.encrypt("123456").split("\\.");
    byte[] data = Base64.getDecoder().decode(parts[1]);
    data[0] ^= 1;
    String tampered = parts[0] + "." + Base64.getEncoder().encodeToString(data);
    assertThrows(IllegalStateException.class, () -> v.decrypt(tampered));
  }

  @Test
  void invalidKeyIsRejected() {
    assertThrows(IllegalArgumentException.class, () -> new Vault("ab".repeat(16)));
  }

  @Test
  void pinValidationPreservesDigitsAndRejectsInvalidValues() {
    assertEquals("001234", Api.pin(Map.of("pin", "001234"), "pin"));
    for (String p : List.of("123", "123456789", "abcd", "12a4"))
      assertThrows(Api.Fault.class, () -> Api.pin(Map.of("pin", p), "pin"));
  }

  Api api() {
    return new Api(
        mock(JdbcTemplate.class),
        vault(),
        mock(CardGateway.class),
        mock(HardwareGateway.class),
        mock(PlatformTransactionManager.class)) {
      @Override
      Map<String, Object> one(String sql, Object... args) {
        return Map.of("active", true, "status", "ACTIVE");
      }
    };
  }

  HttpServletRequest request(String token) {
    HttpServletRequest r = mock(HttpServletRequest.class);
    when(r.getHeader("Authorization")).thenReturn("Bearer " + token);
    return r;
  }

  @Test
  void idleSessionExpiresOnServerWithoutLogout() {
    Api api = api();
    Api.Session s = new Api.Session(1, 2, "KIOSK");
    String token = api.token(s);
    s.last = System.currentTimeMillis() - 136000;
    Api.Fault e = assertThrows(Api.Fault.class, () -> api.session(request(token), "KIOSK"));
    assertEquals(401, e.status);
    assertFalse(api.sessions.containsKey(token));
  }

  @Test
  void userTokenCannotBecomeAdminOrKiosk() {
    Api api = api();
    String token = api.token(new Api.Session(1, 0, "NV"));
    for (String role : List.of("ADMIN", "KIOSK")) {
      Api.Fault e = assertThrows(Api.Fault.class, () -> api.session(request(token), role));
      assertEquals(403, e.status);
    }
  }

  @Test
  void widgetReadsOnlyItsEmployeesCurrentAreasAndEndsWithLoginSession() {
    Api api = api();
    String password = "example-password";
    when(api.db.queryForList(contains("WHERE username=?"), eq("demo")))
        .thenReturn(List.of(Map.of("id", 12L, "full_name", "Demo", "role", "NV", "active", true,
            "password_hash", api.passwords.encode(password))));
    when(api.db.queryForList(contains("permission_entries"), eq(12L)))
        .thenReturn(List.of(Map.of("id", 3L, "name", "Area C"))).thenReturn(List.of());
    var credentials = (Map<?, ?>) api.login(Map.of("username", "demo", "password", password, "sensorWidget", true));
    var widget = request((String) credentials.get("widgetAccess"));
    var login = request((String) credentials.get("token"));
    assertEquals(List.of(Map.of("id", 3L, "name", "Area C", "readings", List.of())), api.widgetAreas(widget));
    assertEquals(List.of(), api.widgetAreas(widget));
    for (String role : List.of("NV", "KIOSK", "ADMIN"))
      assertEquals(401, assertThrows(Api.Fault.class, () -> api.session(widget, role)).status);
    assertEquals(401, assertThrows(Api.Fault.class, () -> api.widgetAreas(login)).status);
    api.logout(login);
    assertEquals(401, assertThrows(Api.Fault.class, () -> api.widgetAreas(widget)).status);
  }

  @Test
  void sensorPollingDoesNotRefreshSession() {
    Api api = api();
    Api.Session s = new Api.Session(1, 2, "KIOSK");
    String token = api.token(s);
    s.last = System.currentTimeMillis() - 60000;
    long before = s.last;
    api.session(request(token), "KIOSK");
    assertEquals(before, s.last);
  }
}
