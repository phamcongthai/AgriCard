package vn.agricard;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.web.bind.annotation.*;

/** Enrollment is password-confirmed. Each biometric proof authorizes ONE exact command. */
@RestController
@RequestMapping("/api/security")
public class SecurityApi {
  private final Api api;

  public SecurityApi(Api api) {
    this.api = api;
  }

  @PostMapping("/enroll")
  Object enroll(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    var user = api.session(r, "NV");
    String hash =
        api.one("SELECT password_hash FROM app_users WHERE id=?", user.user)
            .get("password_hash")
            .toString();
    if (!api.passwords.matches(Api.s(b, "password"), hash))
      throw new Api.Fault(401, "Mật khẩu xác nhận không đúng.");
    String key = Api.text(b, "publicKey", 500);
    if (!CommandProof.verify(key, "AGRICARD-ENROLL-1|" + user.user, Api.s(b, "signature")))
      throw new Api.Fault(400, "Chữ ký đăng ký không hợp lệ.");
    api.db.update(
        "INSERT INTO biometric_keys(user_id,public_key) VALUES(?,?) "
            + "ON CONFLICT(user_id) DO UPDATE SET public_key=excluded.public_key",
        user.user,
        key);
    api.db.update("DELETE FROM security_challenges WHERE user_id=?", user.user);
    api.log(user.user, null, null, "BIOMETRIC_ENROLL", "Đăng ký khóa ứng dụng", "SUCCESS");
    return Map.of("ok", true);
  }

  @PostMapping("/challenge")
  Object challenge(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    var user = api.session(r, "NV");
    long device = Api.num(b.get("deviceId"));
    var d = api.one("SELECT area_id,type FROM devices WHERE id=?", device);
    api.access(
        user,
        Api.num(d.get("area_id")),
        Api.s(b, "action").equals("AUTO") ? "AUTO" : d.get("type").toString());
    String bearer = Objects.toString(r.getHeader("Authorization"), "");
    String payload =
        "AGRICARD-PROOF-1|"
            + UUID.randomUUID()
            + "|"
            + user.user
            + "|"
            + CommandProof.sha256(bearer)
            + "|"
            + CommandProof.sha256(CommandProof.intent(device, b));
    String id = UUID.randomUUID().toString();
    api.db.update("DELETE FROM security_challenges WHERE expires_at<now()");
    api.db.update(
        "INSERT INTO security_challenges(id,user_id,payload,intent_hash,session_hash,expires_at) "
            + "VALUES(?,?,?,?,?,now()+interval '60 seconds')",
        id,
        user.user,
        payload,
        CommandProof.sha256(CommandProof.intent(device, b)),
        CommandProof.sha256(bearer));
    return Map.of("challengeId", id, "payload", payload, "expiresIn", 60);
  }
}
