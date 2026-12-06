package vn.agricard;

import jakarta.servlet.http.HttpServletRequest;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class Api implements ApplicationRunner {
  @org.springframework.beans.factory.annotation.Autowired MqttDevices mqtt;
  final JdbcTemplate db;
  final Vault vault;
  final CardGateway gateway;
  final TransactionTemplate tx;
  final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(11);
  final Map<String, Session> sessions = new ConcurrentHashMap<>();
  final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2);

  static class Session {
    final long user, card;
    volatile long last;
    final String role;

    Session(long u, long c, String r) {
      user = u;
      card = c;
      role = r;
      last = System.currentTimeMillis();
    }
  }

  public static class Fault extends RuntimeException {
    int status;

    public Fault(int s, String m) {
      super(m);
      status = s;
    }
  }

  public Api(JdbcTemplate d, Vault v, CardGateway g, PlatformTransactionManager tm) {
    db = d;
    vault = v;
    gateway = g;
    tx = new TransactionTemplate(tm);
  }

  @ExceptionHandler(Fault.class)
  ResponseEntity<?> fault(Fault f) {
    return ResponseEntity.status(f.status).body(Map.of("error", f.getMessage()));
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<?> conflict(Exception f) {
    return ResponseEntity.status(409)
        .body(Map.of("error", "Dữ liệu đã tồn tại hoặc đang được sử dụng. Vui lòng kiểm tra lại."));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<?> unexpected(Exception f) {
    System.err.println("API error: " + f.getClass().getSimpleName());
    return ResponseEntity.status(500)
        .body(
            Map.of("error", "Không thể hoàn tất thao tác. Dữ liệu chưa được xác nhận thành công."));
  }

  static String s(Map<String, Object> b, String k) {
    return Objects.toString(b.get(k), "").trim();
  }

  static long num(Object x) {
    try {
      return Long.parseLong(x.toString());
    } catch (Exception e) {
      throw new Fault(400, "Mã dữ liệu không hợp lệ.");
    }
  }

  static void need(boolean v, String m) {
    if (!v) throw new Fault(400, m);
  }

  static String text(Map<String, Object> b, String k, int max) {
    String v = s(b, k);
    need(!v.isBlank() && v.length() <= max, "Vui lòng nhập " + k + " hợp lệ.");
    return v;
  }

  static String pin(Map<String, Object> b, String k) {
    String v = s(b, k);
    need(v.matches("[0-9]{4,8}"), "PIN gồm 4 đến 8 chữ số.");
    return v;
  }

  Map<String, Object> one(String sql, Object... args) {
    var rows = db.queryForList(sql, args);
    if (rows.isEmpty()) throw new Fault(404, "Không tìm thấy dữ liệu.");
    return rows.getFirst();
  }

  long id(Map<String, Object> b, String key) {
    return num(b.get(key));
  }

  String token(Session session) {
    String t = UUID.randomUUID().toString() + UUID.randomUUID().toString();
    sessions.put(t, session);
    return t;
  }

  Session session(HttpServletRequest r, String expected) {
    String key = Objects.toString(r.getHeader("Authorization"), "").replaceFirst("^Bearer ", "");
    Session z = sessions.get(key);
    if (z == null) throw new Fault(401, "Vui lòng đăng nhập.");
    long timeout = z.role.equals("KIOSK") ? 135000 : 8 * 3600000;
    if (System.currentTimeMillis() - z.last > timeout) {
      sessions.remove(key);
      throw new Fault(401, "Phiên đã hết hạn. Vui lòng xác thực lại.");
    }
    var user = one("SELECT active,role FROM app_users WHERE id=?", z.user);
    if (!Boolean.TRUE.equals(user.get("active"))) throw new Fault(403, "Tài khoản đã bị khóa.");
    if (z.card > 0
        && !one("SELECT status FROM cards WHERE id=?", z.card).get("status").equals("ACTIVE"))
      throw new Fault(403, "Thẻ đã khóa hoặc thu hồi.");
    if (expected != null && !z.role.equals(expected))
      throw new Fault(403, "Bạn không có quyền thực hiện thao tác này.");
    return z;
  }

  void log(long user, Long area, Long device, String action, String detail, String status) {
    db.update(
        "INSERT INTO action_logs(user_id,area_id,device_id,action,detail,status,completed_at)"
            + " VALUES(?,?,?,?,?,?,CASE WHEN ?='SENT' THEN NULL ELSE now() END)",
        user == 0 ? null : user,
        area,
        device,
        action,
        detail,
        status,
        status);
  }

  void access(Session z, long area, String action) {
    if (!allowed(z, area, action)) {
      log(z.user, area, null, "DENIED", action, "REJECTED");
      throw new Fault(403, "Bạn không có quyền tại area hoặc thao tác này.");
    }
  }

  boolean allowed(Session z, long area, String action) {
    return Boolean.TRUE.equals(
        db.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM app_users u JOIN permission_entries p ON"
                + " p.group_id=u.group_id JOIN areas a ON a.id=p.area_id WHERE u.id=? AND a.id=?"
                + " AND a.active AND (?='' OR p.action=?))",
            Boolean.class,
            z.user,
            area,
            action,
            action));
  }

  @Override
  public void run(ApplicationArguments args) {
    db.execute(
        "CREATE TABLE IF NOT EXISTS schema_migrations(version INTEGER PRIMARY KEY,applied_at"
            + " TIMESTAMPTZ DEFAULT now())");
    if (db.queryForObject("SELECT count(*) FROM schema_migrations WHERE version=2", Long.class)
        == 0)
      tx.executeWithoutResult(t -> {
        db.execute(
            "ALTER TABLE permission_entries DROP CONSTRAINT IF EXISTS"
                + " permission_entries_action_check");
        db.execute(
            "ALTER TABLE permission_entries ADD CONSTRAINT permission_entries_action_check"
                + " CHECK(action IN ('VIEW','PUMP','LIGHT','AUTO'))");
        db.execute("DROP INDEX IF EXISTS one_active_card");
        db.execute(
            "CREATE UNIQUE INDEX one_active_card ON cards(user_id) WHERE status IN"
                + " ('ACTIVE','LOCKED','PIN_BLOCKED')");
        db.update("INSERT INTO schema_migrations(version) VALUES(2)");
      });
    if (db.queryForObject(
            "SELECT count(*) FROM pg_constraint WHERE conname='user_group_fk'", Long.class)
        == 0)
      db.execute(
          "ALTER TABLE app_users ADD CONSTRAINT user_group_fk FOREIGN KEY(group_id) REFERENCES"
              + " permission_groups(id)");
    if (db.queryForObject("SELECT count(*) FROM app_users", Long.class) == 0) {
      db.update(
          "INSERT INTO app_users(username,password_hash,full_name,role) VALUES(?,?,?,'ADMIN')",
          "admin",
          passwords.encode(System.getenv("AGRI_ADMIN_PASSWORD")),
          "Quản trị viên");
      // Demo employees/password hashes are SQL fixtures, not credentials embedded in runtime code.
    }
    if (db.queryForObject("SELECT count(*) FROM areas", Long.class) == 0) {
      for (String[] a :
          new String[][] {
            {"Nhà kính A", "Rau sạch • 1.200 m²"},
            {"Vườn rau B", "Canh tác ngoài trời • 2.000 m²"},
            {"Vườn cây C", "Cây ăn quả • 3.500 m²"}
          }) {
        long n =
            db.queryForObject(
                "INSERT INTO areas(name,description) VALUES(?,?) RETURNING id",
                Long.class,
                a[0],
                a[1]);
        setupArea(n, a[0]);
      }
    }
    if (db.queryForObject("SELECT count(*) FROM permission_groups", Long.class) == 0) {
      long g =
          db.queryForObject(
              "INSERT INTO permission_groups(name,description) VALUES('Chăm sóc nhà kính','Điều"
                  + " khiển nhà kính A, theo dõi vườn rau B') RETURNING id",
              Long.class);
      var areas = db.queryForList("SELECT id FROM areas ORDER BY id");
      long a = num(areas.get(0).get("id")), b = num(areas.get(1).get("id"));
      for (String op : List.of("PUMP", "LIGHT", "AUTO"))
        db.update("INSERT INTO permission_entries VALUES(?,?,?)", g, a, op);
      db.update("INSERT INTO permission_entries VALUES(?,?,?)", g, b, "VIEW");
    }
    if (db.queryForObject("SELECT count(*) FROM sensor_readings", Long.class) == 0) sample();
    db.update(
        "UPDATE card_requests SET status='FAILED',note='Quá trình cấp thẻ bị gián đoạn. Vui lòng"
            + " cấp lại.' WHERE status='PROVISIONING'");
    db.update("UPDATE cards SET status='FAILED' WHERE status='PROVISIONING'");
    db.update(
        "UPDATE action_logs SET status='FAILED',detail=detail||' • Server khởi động"
            + " lại',completed_at=now() WHERE status='SENT'");
  }

  void setupArea(long n, String name) {
    db.update(
        "INSERT INTO devices(area_id,name,type) VALUES(?,?,'PUMP'),(?,?,'LIGHT')",
        n,
        "Bơm tưới",
        n,
        "Đèn trồng cây");
    for (String[] s :
        new String[][] {{"TEMP", "°C"}, {"HUMIDITY", "%"}, {"SOIL", "%"}, {"LIGHT", "lux"}})
      db.update("INSERT INTO sensors(area_id,type,unit) VALUES(?,?,?)", n, s[0], s[1]);
  }

  @PostMapping("/auth/login")
  Object login(@RequestBody Map<String, Object> b) {
    var rows = db.queryForList("SELECT * FROM app_users WHERE username=?", s(b, "username"));
    if (rows.isEmpty()
        || !passwords.matches(s(b, "password"), rows.getFirst().get("password_hash").toString()))
      throw new Fault(401, "Tài khoản hoặc mật khẩu không đúng.");
    var u = rows.getFirst();
    if (!Boolean.TRUE.equals(u.get("active"))) throw new Fault(403, "Tài khoản đã bị khóa.");
    String role = u.get("role").toString();
    return Map.of(
        "token",
        token(new Session(num(u.get("id")), 0, role)),
        "role",
        role,
        "name",
        u.get("full_name"));
  }

  @PostMapping("/auth/logout")
  Object logout(HttpServletRequest r) {
    String key = Objects.toString(r.getHeader("Authorization"), "").replaceFirst("^Bearer ", "");
    Session z = sessions.remove(key);
    if (z != null && z.card > 0)
      log(z.user, null, null, "SESSION_END", "Kết thúc phiên kiosk", "SUCCESS");
    return Map.of("ok", true);
  }

  @GetMapping("/me")
  Object me(HttpServletRequest r) {
    Session z = session(r, null);
    return one(
        "SELECT id,username,full_name,role,active,group_id FROM app_users WHERE id=?", z.user);
  }

  @PostMapping("/me/password")
  Object password(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    Session z = session(r, null);
    var u = one("SELECT password_hash FROM app_users WHERE id=?", z.user);
    need(
        passwords.matches(s(b, "oldPassword"), u.get("password_hash").toString()),
        "Mật khẩu hiện tại không đúng.");
    String fresh = text(b, "newPassword", 100);
    need(fresh.length() >= 8, "Mật khẩu mới cần ít nhất 8 ký tự.");
    db.update("UPDATE app_users SET password_hash=? WHERE id=?", passwords.encode(fresh), z.user);
    return Map.of("ok", true);
  }

  @GetMapping("/public/areas")
  Object publicAreas() {
    return areas(null);
  }

  Object areas(Session z) {
    List<Map<String, Object>> list =
        z == null
            ? db.queryForList("SELECT * FROM areas WHERE active ORDER BY id")
            : db.queryForList(
                "SELECT DISTINCT a.* FROM areas a JOIN permission_entries p ON p.area_id=a.id JOIN"
                    + " app_users u ON u.group_id=p.group_id WHERE u.id=? AND a.active ORDER BY"
                    + " a.id",
                z.user);
    for (var a : list) {
      long n = num(a.get("id"));
      a.put("devices", db.queryForList("SELECT * FROM devices WHERE area_id=? ORDER BY id", n));
      a.put(
          "readings",
          db.queryForList(
              "SELECT s.id,s.type,s.unit,x.value,x.measured_at FROM sensors s LEFT JOIN LATERAL"
                  + " (SELECT value,measured_at FROM sensor_readings WHERE sensor_id=s.id ORDER BY"
                  + " measured_at DESC LIMIT 1)x ON true WHERE s.area_id=? ORDER BY s.id",
              n));
      if (z != null)
        a.put(
            "permissions",
            db.queryForList(
                "SELECT action FROM permission_entries WHERE group_id=(SELECT group_id FROM"
                    + " app_users WHERE id=?) AND area_id=?",
                z.user,
                n));
    }
    return list;
  }

  @GetMapping("/public/readings/{area}")
  Object publicReadings(@PathVariable long area) {
    return db.queryForList(
        "SELECT s.type,s.unit,r.value,r.measured_at FROM sensor_readings r JOIN sensors s ON"
            + " s.id=r.sensor_id JOIN areas a ON a.id=s.area_id WHERE a.active AND s.area_id=? AND"
            + " r.measured_at>now()-interval '24 hours' ORDER BY r.measured_at DESC LIMIT 240",
        area);
  }

  @GetMapping("/employee/overview")
  Object employee(HttpServletRequest r) {
    Session z = session(r, "NV");
    var req =
        db.queryForList(
            "SELECT id,full_name,dob,cccd,photo,status,note,created_at FROM card_requests WHERE"
                + " user_id=? ORDER BY id DESC LIMIT 1",
            z.user);
    var cards =
        db.queryForList(
            "SELECT id,serial,status,photo,issued_at,profile_ascii FROM cards WHERE user_id=? AND"
                + " status<>'FAILED' ORDER BY id DESC",
            z.user);
    return Map.of("requests", req, "cards", cards, "areas", areas(z));
  }

  @PostMapping("/employee/requests")
  Object request(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    Session z = session(r, "NV");
    String name = text(b, "fullName", 80),
        cccd = s(b, "cccd"),
        photo = text(b, "photo", 30000),
        pin = pin(b, "pin");
    need(cccd.matches("[0-9]{12}"), "CCCD cần đúng 12 chữ số.");
    LocalDate dob;
    try {
      dob = LocalDate.parse(s(b, "dob"));
    } catch (Exception e) {
      throw new Fault(400, "Ngày sinh không hợp lệ.");
    }
    need(
        dob.isBefore(LocalDate.now()) && dob.isAfter(LocalDate.of(1900, 1, 1)),
        "Ngày sinh không hợp lệ.");
    need(photo.startsWith("data:image/jpeg;base64,"), "Ảnh phải là JPEG.");
    try {
      byte[] bytes = Base64.getDecoder().decode(photo.substring(photo.indexOf(',') + 1));
      need(bytes.length > 50 && bytes.length <= 12288, "Ảnh nén phải nhỏ hơn 12 KB.");
      BufferedImage im = ImageIO.read(new ByteArrayInputStream(bytes));
      need(
          im != null && im.getWidth() <= 600 && im.getHeight() <= 600,
          "Ảnh cần tối đa 600 × 600 pixel.");
    } catch (Fault e) {
      throw e;
    } catch (Exception e) {
      throw new Fault(400, "Ảnh không hợp lệ.");
    }
    need(
        db.queryForObject(
                "SELECT count(*) FROM cards WHERE user_id=? AND status IN"
                    + " ('ACTIVE','LOCKED','PIN_BLOCKED')",
                Long.class,
                z.user)
            == 0,
        "Bạn đã có thẻ. Liên hệ admin để thu hồi/cấp lại.");
    need(
        db.queryForObject(
                "SELECT count(*) FROM card_requests WHERE cccd=? AND user_id<>? AND status NOT IN"
                    + " ('REJECTED','REVISION')",
                Long.class,
                cccd,
                z.user)
            == 0,
        "CCCD đã được sử dụng.");
    return tx.execute(t -> {
      db.update(
          "UPDATE card_requests SET status='SUPERSEDED' WHERE user_id=? AND status='REVISION'",
          z.user);
      long n =
          db.queryForObject(
              "INSERT INTO card_requests(user_id,full_name,dob,cccd,photo,pin_cipher)"
                  + " VALUES(?,?,?,?,?,?) RETURNING id",
              Long.class,
              z.user,
              name,
              java.sql.Date.valueOf(dob),
              cccd,
              photo,
              vault.encrypt(pin));
      db.update("UPDATE app_users SET full_name=? WHERE id=?", name, z.user);
      return Map.of("id", n);
    });
  }

  @GetMapping("/admin/overview")
  Object overview(HttpServletRequest r) {
    session(r, "ADMIN");
    return Map.of(
        "users",
        db.queryForObject("SELECT count(*) FROM app_users WHERE role='NV'", Long.class),
        "pending",
        db.queryForObject(
            "SELECT count(*) FROM card_requests WHERE status IN ('PENDING','FAILED')", Long.class),
        "cards",
        db.queryForObject("SELECT count(*) FROM cards WHERE status='ACTIVE'", Long.class),
        "online",
        db.queryForObject("SELECT count(*) FROM devices WHERE online", Long.class),
        "areas",
        db.queryForObject("SELECT count(*) FROM areas WHERE active", Long.class),
        "logs",
        db.queryForList(
            "SELECT l.*,u.full_name,a.name area_name FROM action_logs l LEFT JOIN app_users u ON"
                + " u.id=l.user_id LEFT JOIN areas a ON a.id=l.area_id ORDER BY l.id DESC LIMIT"
                + " 8"));
  }

  @GetMapping("/admin/users")
  Object users(HttpServletRequest r) {
    session(r, "ADMIN");
    return db.queryForList(
        "SELECT u.id,u.username,u.full_name,u.role,u.active,u.group_id,u.created_at,g.name"
            + " group_name FROM app_users u LEFT JOIN permission_groups g ON g.id=u.group_id ORDER"
            + " BY u.id");
  }

  @PostMapping("/admin/users")
  Object createUser(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    session(r, "ADMIN");
    String name = text(b, "fullName", 80),
        username = text(b, "username", 40),
        pass = text(b, "password", 100);
    need(username.matches("[a-zA-Z0-9_.-]{3,40}"), "Tên tài khoản cần 3–40 ký tự không dấu.");
    need(pass.length() >= 8, "Mật khẩu cần ít nhất 8 ký tự.");
    db.update(
        "INSERT INTO app_users(username,password_hash,full_name,role) VALUES(?,?,?,'NV')",
        username,
        passwords.encode(pass),
        name);
    return Map.of("ok", true);
  }

  @PutMapping("/admin/users/{uid}")
  Object updateUser(
      HttpServletRequest r, @PathVariable long uid, @RequestBody Map<String, Object> b) {
    Session z = session(r, "ADMIN");
    var u = one("SELECT role FROM app_users WHERE id=?", uid);
    need(!u.get("role").equals("ADMIN"), "Không sửa quản trị viên tại đây.");
    Long group = b.get("groupId") == null ? null : id(b, "groupId");
    if (group != null) one("SELECT id FROM permission_groups WHERE id=?", group);
    boolean active = Boolean.TRUE.equals(b.get("active"));
    db.update("UPDATE app_users SET active=?,group_id=? WHERE id=?", active, group, uid);
    if (!active) sessions.entrySet().removeIf(e -> e.getValue().user == uid);
    log(z.user, null, null, "USER_UPDATE", "Tài khoản #" + uid, "SUCCESS");
    return Map.of("ok", true);
  }

  @GetMapping("/admin/groups")
  Object groups(HttpServletRequest r) {
    session(r, "ADMIN");
    var groups = db.queryForList("SELECT * FROM permission_groups ORDER BY id");
    for (var g : groups) {
      g.put(
          "entries",
          db.queryForList(
              "SELECT area_id,action FROM permission_entries WHERE group_id=?", g.get("id")));
      g.put(
          "members",
          db.queryForObject(
              "SELECT count(*) FROM app_users WHERE group_id=?", Long.class, g.get("id")));
    }
    return groups;
  }

  @PostMapping("/admin/groups")
  Object saveGroup(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    Session z = session(r, "ADMIN");
    String name = text(b, "name", 80);
    long existing = b.get("id") == null ? 0 : id(b, "id");
    need(b.get("entries") instanceof List, "Ma trận quyền chưa hợp lệ.");
    var entries = (List<Map<String, Object>>) b.get("entries");
    return tx.execute(t -> {
      long n = existing;
      if (n == 0)
        n =
            db.queryForObject(
                "INSERT INTO permission_groups(name,description) VALUES(?,?) RETURNING id",
                Long.class,
                name,
                s(b, "description"));
      else {
        one("SELECT id FROM permission_groups WHERE id=?", n);
        db.update(
            "UPDATE permission_groups SET name=?,description=? WHERE id=?",
            name,
            s(b, "description"),
            n);
        db.update("DELETE FROM permission_entries WHERE group_id=?", n);
      }
      for (var e : entries) {
        long area = id(e, "areaId");
        one("SELECT id FROM areas WHERE id=?", area);
        String op = s(e, "action");
        need(List.of("VIEW", "PUMP", "LIGHT", "AUTO").contains(op), "Thao tác không hợp lệ.");
        db.update(
            "INSERT INTO permission_entries VALUES(?,?,?) ON CONFLICT DO NOTHING", n, area, op);
      }
      log(z.user, null, null, "GROUP_UPDATE", name, "SUCCESS");
      return Map.of("id", n);
    });
  }

  @GetMapping("/admin/requests")
  Object requests(HttpServletRequest r) {
    session(r, "ADMIN");
    return db.queryForList(
        "SELECT"
            + " r.id,r.user_id,r.full_name,r.dob,r.cccd,r.photo,r.status,r.note,r.created_at,u.username"
            + " FROM card_requests r JOIN app_users u ON u.id=r.user_id ORDER BY r.id DESC");
  }

  @PostMapping("/admin/requests/{rid}/review")
  Object review(HttpServletRequest r, @PathVariable long rid, @RequestBody Map<String, Object> b) {
    Session z = session(r, "ADMIN");
    String status = s(b, "status");
    need(List.of("REVISION", "REJECTED").contains(status), "Trạng thái không hợp lệ.");
    String note = text(b, "note", 500);
    need(
        db.update(
                "UPDATE card_requests SET status=?,note=?,reviewer_id=?,updated_at=now() WHERE id=?"
                    + " AND status IN ('PENDING','FAILED')",
                status,
                note,
                z.user,
                rid)
            == 1,
        "Yêu cầu đã được xử lý.");
    return Map.of("ok", true);
  }

  @PostMapping("/admin/requests/{rid}/issue")
  synchronized Object issue(
      HttpServletRequest r, @PathVariable long rid, @RequestBody Map<String, Object> b) {
    Session z = session(r, "ADMIN");
    long group = id(b, "groupId");
    one("SELECT id FROM permission_groups WHERE id=?", group);
    var req = one("SELECT * FROM card_requests WHERE id=?", rid);
    need(
        List.of("PENDING", "FAILED").contains(req.get("status")),
        "Yêu cầu không thể cấp thẻ ở trạng thái này.");
    long user = num(req.get("user_id"));
    need(
        db.queryForObject(
                "SELECT count(*) FROM cards WHERE user_id=? AND status IN"
                    + " ('ACTIVE','LOCKED','PIN_BLOCKED')",
                Long.class,
                user)
            == 0,
        "Nhân viên đã có thẻ. Thu hồi thẻ cũ trước.");
    String serial = "AG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    String aid =
        "F041475249" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    String profile =
        Normalizer.normalize(
                serial
                    + "|"
                    + user
                    + "|"
                    + req.get("full_name")
                    + "|"
                    + req.get("dob")
                    + "|"
                    + req.get("cccd"),
                Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "")
            .replace('Đ', 'D')
            .replace('đ', 'd')
            .replaceAll("[^\\x20-\\x7E]", "");
    need(profile.getBytes(StandardCharsets.US_ASCII).length <= 512, "Hồ sơ thẻ quá dài.");
    long card =
        tx.execute(t -> {
          db.update(
              "UPDATE card_requests SET status='PROVISIONING',reviewer_id=?,updated_at=now()"
                  + " WHERE id=?",
              z.user,
              rid);
          return db.queryForObject(
              "INSERT INTO"
                  + " cards(user_id,request_id,serial,aid,status,profile_ascii,photo,pin_cipher)"
                  + " VALUES(?,?,?,?,'PROVISIONING',?,?,?) RETURNING id",
              Long.class,
              user,
              rid,
              serial,
              aid,
              profile,
              req.get("photo"),
              req.get("pin_cipher"));
        });
    try {
      String photo = req.get("photo").toString();
      byte[] authBytes = new byte[16];
      new java.security.SecureRandom().nextBytes(authBytes);
      String authKey = HexFormat.of().formatHex(authBytes);
      db.update("UPDATE cards SET auth_key_cipher=? WHERE id=?", vault.encrypt(authKey), card);
      String image =
          HexFormat.of()
              .formatHex(Base64.getDecoder().decode(photo.substring(photo.indexOf(',') + 1)));
      gateway.call(
          "PROVISION",
          aid,
          vault.decrypt(req.get("pin_cipher").toString()),
          HexFormat.of().formatHex(profile.getBytes(StandardCharsets.US_ASCII)),
          image,
          authKey);
      tx.executeWithoutResult(t -> {
        db.update("UPDATE cards SET status='ACTIVE' WHERE id=?", card);
        db.update(
            "UPDATE card_requests SET status='ISSUED',note='',updated_at=now() WHERE id=?", rid);
        db.update("UPDATE app_users SET group_id=? WHERE id=?", group, user);
        log(z.user, null, null, "CARD_ISSUE", serial, "SUCCESS");
      });
      return Map.of("serial", serial, "id", card);
    } catch (Exception e) {
      db.update("UPDATE cards SET status='FAILED' WHERE id=?", card);
      db.update(
          "UPDATE card_requests SET status='FAILED',note='Ghi thẻ chưa hoàn tất. Admin có thể thử"
              + " lại.',updated_at=now() WHERE id=?",
          rid);
      log(z.user, null, null, "CARD_ISSUE", serial, "FAILED");
      throw e;
    }
  }

  @GetMapping("/admin/cards")
  Object cards(HttpServletRequest r) {
    session(r, "ADMIN");
    return db.queryForList(
        "SELECT"
            + " c.id,c.user_id,c.serial,c.aid,c.status,c.photo,c.profile_ascii,c.issued_at,u.full_name"
            + " FROM cards c JOIN app_users u ON u.id=c.user_id ORDER BY c.id DESC");
  }

  @PostMapping("/admin/cards/{cid}/status")
  Object cardStatus(
      HttpServletRequest r, @PathVariable long cid, @RequestBody Map<String, Object> b) {
    Session z = session(r, "ADMIN");
    String status = s(b, "status");
    need(List.of("ACTIVE", "LOCKED", "REVOKED").contains(status), "Trạng thái không hợp lệ.");
    var c = one("SELECT * FROM cards WHERE id=?", cid);
    need(
        !c.get("status").equals("PIN_BLOCKED") || status.equals("REVOKED"),
        "PIN đã khóa: cần thu hồi và cấp lại thẻ.");
    need(
        List.of("ACTIVE", "LOCKED", "PIN_BLOCKED").contains(c.get("status")),
        "Thẻ đã thu hồi hoặc cấp lỗi.");
    db.update("UPDATE cards SET status=? WHERE id=?", status, cid);
    sessions.entrySet().removeIf(e -> e.getValue().card == cid);
    log(z.user, null, null, "CARD_" + status, c.get("serial").toString(), "SUCCESS");
    return Map.of("ok", true);
  }

  @PostMapping("/admin/cards/{cid}/read")
  Object readCard(HttpServletRequest r, @PathVariable long cid) {
    session(r, "ADMIN");
    var c = one("SELECT * FROM cards WHERE id=?", cid);
    need(c.get("status").equals("ACTIVE"), "Chỉ đọc thẻ đang hoạt động.");
    String[] result =
        gateway.call(
            "READ", c.get("aid").toString(), vault.decrypt(c.get("pin_cipher").toString()), "", "");
    return Map.of(
        "profile",
        new String(HexFormat.of().parseHex(result[1]), StandardCharsets.US_ASCII),
        "photo",
        "data:image/jpeg;base64,"
            + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(result[2])),
        "source",
        "Oracle Java Card Simulator · APDU");
  }

  @GetMapping("/kiosk/cards")
  Object kioskCards() {
    return db.queryForList(
        "SELECT c.id,c.serial,u.full_name FROM cards c JOIN app_users u ON u.id=c.user_id WHERE"
            + " c.status='ACTIVE' AND u.active ORDER BY c.id");
  }

  @PostMapping("/kiosk/login")
  Object kioskLogin(@RequestBody Map<String, Object> b) {
    long card = id(b, "cardId");
    String pin = pin(b, "pin");
    var c =
        one(
            "SELECT c.*,u.active,u.full_name FROM cards c JOIN app_users u ON u.id=c.user_id WHERE"
                + " c.id=?",
            card);
    need(
        c.get("status").equals("ACTIVE") && Boolean.TRUE.equals(c.get("active")),
        "Thẻ hoặc tài khoản không hoạt động.");
    String[] result;
    try {
      if (c.get("auth_key_cipher") == null)
        throw new Fault(
            409,
            "Thẻ cũ chưa có khóa mật mã. Admin cần thu hồi và cấp thẻ mới trên nhánh bảo mật.");
      byte[] challenge = new byte[32];
      new java.security.SecureRandom().nextBytes(challenge);
      result =
          gateway.call(
              "PROVE", c.get("aid").toString(), pin, HexFormat.of().formatHex(challenge), "");
      if (!CardProof.verify(
          vault.decrypt(c.get("auth_key_cipher").toString()), challenge, result[2]))
        throw new Fault(403, "Thẻ không chứng minh được khóa mật mã hợp lệ.");
    } catch (Fault e) {
      log(
          num(c.get("user_id")),
          null,
          null,
          "CARD_AUTH_FAILED",
          e.status == 423 ? "PIN khóa" : "Xác thực không thành công",
          "REJECTED");
      if (e.status == 423) {
        db.update("UPDATE cards SET status='PIN_BLOCKED' WHERE id=?", card);
        sessions.entrySet().removeIf(x -> x.getValue().card == card);
      }
      throw e;
    }
    String profile = new String(HexFormat.of().parseHex(result[1]), StandardCharsets.US_ASCII);
    need(profile.equals(c.get("profile_ascii")), "Danh tính trên thẻ không khớp hồ sơ.");
    long uid = num(c.get("user_id"));
    Session z = new Session(uid, card, "KIOSK");
    log(uid, null, null, "CARD_LOGIN", c.get("serial").toString(), "SUCCESS");
    return Map.of(
        "token",
        token(z),
        "name",
        c.get("full_name"),
        "photo",
        c.get("photo"),
        "serial",
        c.get("serial"),
        "expiresAt",
        z.last + 135000);
  }

  @GetMapping("/kiosk/areas")
  Object kioskAreas(HttpServletRequest r) {
    return areas(session(r, "KIOSK"));
  }

  @PostMapping("/kiosk/touch")
  Object touch(HttpServletRequest r) {
    Session z = session(r, "KIOSK");
    z.last = System.currentTimeMillis();
    return Map.of("expiresAt", z.last + 135000);
  }

  @PostMapping("/kiosk/pin")
  Object changePin(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    Session z = session(r, "KIOSK");
    String old = pin(b, "oldPin"), fresh = pin(b, "newPin");
    need(!old.equals(fresh), "PIN mới phải khác PIN hiện tại.");
    var c = one("SELECT aid FROM cards WHERE id=?", z.card);
    try {
      gateway.call(
          "CHANGE",
          c.get("aid").toString(),
          old,
          HexFormat.of().formatHex(fresh.getBytes(StandardCharsets.US_ASCII)),
          "");
    } catch (Fault e) {
      if (e.status == 423) {
        db.update("UPDATE cards SET status='PIN_BLOCKED' WHERE id=?", z.card);
        sessions.entrySet().removeIf(entry -> entry.getValue().card == z.card);
      }
      log(z.user, null, null, "PIN_CHANGE_FAILED", "Không xác thực được PIN hiện tại", "REJECTED");
      throw e;
    }
    String encrypted = vault.encrypt(fresh);
    tx.executeWithoutResult(t -> {
      db.update("UPDATE cards SET pin_cipher=? WHERE id=?", encrypted, z.card);
      db.update(
          "UPDATE card_requests SET pin_cipher=? WHERE id=(SELECT request_id FROM cards WHERE"
              + " id=?)",
          encrypted,
          z.card);
    });
    log(z.user, null, null, "PIN_CHANGE", "Đổi PIN thành công", "SUCCESS");
    z.last = System.currentTimeMillis();
    return Map.of("ok", true);
  }

  @GetMapping("/kiosk/readings/{area}")
  Object kioskReadings(HttpServletRequest r, @PathVariable long area) {
    Session z = session(r, "KIOSK");
    access(z, area, "");
    return publicReadings(area);
  }

  @GetMapping("/kiosk/logs/{area}")
  Object kioskLogs(HttpServletRequest r, @PathVariable long area) {
    Session z = session(r, "KIOSK");
    access(z, area, "");
    return logs(area);
  }

  Object logs(Long area) {
    return db.queryForList(
        "SELECT l.*,u.full_name,a.name area_name,d.name device_name FROM action_logs l LEFT JOIN"
            + " app_users u ON u.id=l.user_id LEFT JOIN areas a ON a.id=l.area_id LEFT JOIN devices"
            + " d ON d.id=l.device_id WHERE (?::bigint IS NULL OR l.area_id=?) ORDER BY l.id DESC"
            + " LIMIT 200",
        area,
        area);
  }

  @GetMapping("/employee/logs/{area}")
  Object employeeLogs(HttpServletRequest r, @PathVariable long area) {
    Session z = session(r, "NV");
    access(z, area, "");
    return logs(area);
  }

  @GetMapping("/admin/logs")
  Object adminLogs(HttpServletRequest r, @RequestParam(required = false) Long area) {
    session(r, "ADMIN");
    return logs(area);
  }

  @GetMapping("/admin/areas")
  Object adminAreas(HttpServletRequest r) {
    session(r, "ADMIN");
    return areas(null);
  }

  @PostMapping("/admin/areas")
  Object addArea(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    session(r, "ADMIN");
    String name = text(b, "name", 80);
    return tx.execute(t -> {
      long n =
          db.queryForObject(
              "INSERT INTO areas(name,description) VALUES(?,?) RETURNING id",
              Long.class,
              name,
              s(b, "description"));
      setupArea(n, name);
      return Map.of("id", n);
    });
  }

  @PostMapping("/admin/devices/{device}/simulation")
  Object simulation(
      HttpServletRequest r, @PathVariable long device, @RequestBody Map<String, Object> b) {
    session(r, "ADMIN");
    one("SELECT id FROM devices WHERE id=?", device);
    db.update(
        "UPDATE devices SET online=? WHERE id=?", Boolean.TRUE.equals(b.get("online")), device);
    return Map.of("ok", true);
  }

  @PostMapping("/admin/sensors/{sensor}/sample")
  Object sampleManual(
      HttpServletRequest r, @PathVariable long sensor, @RequestBody Map<String, Object> b) {
    session(r, "ADMIN");
    var row = one("SELECT type FROM sensors WHERE id=?", sensor);
    double v;
    try {
      v = Double.parseDouble(s(b, "value"));
    } catch (Exception e) {
      throw new Fault(400, "Giá trị không hợp lệ.");
    }
    need(
        Double.isFinite(v) && v >= 0 && v <= (row.get("type").equals("LIGHT") ? 100000 : 100),
        "Giá trị ngoài phạm vi.");
    db.update("INSERT INTO sensor_readings(sensor_id,value) VALUES(?,?)", sensor, v);
    return Map.of("ok", true);
  }

  @PostMapping({"/kiosk/devices/{device}/command", "/employee/devices/{device}/command"})
  Object command(
      HttpServletRequest r, @PathVariable long device, @RequestBody Map<String, Object> b) {
    Session z = session(r, r.getRequestURI().contains("/employee/") ? "NV" : "KIOSK");
    var d = one("SELECT * FROM devices WHERE id=?", device);
    long area = num(d.get("area_id"));
    String action = s(b, "action");
    need(List.of("ON", "OFF", "AUTO", "IRRIGATE").contains(action), "Lệnh không hợp lệ.");
    need(
        !action.equals("AUTO") || d.get("type").equals("PUMP"),
        "Chế độ tự động này chỉ dành cho bơm.");
    String permission = action.equals("AUTO") ? "AUTO" : d.get("type").toString();
    access(z, area, permission);
    need(
        !action.equals("IRRIGATE") || d.get("type").equals("PUMP"),
        "Chỉ bơm hỗ trợ tưới theo thời gian.");
    int seconds = b.get("duration") == null ? 10 : (int) id(b, "duration");
    need(seconds >= 1 && seconds <= 300, "Thời gian phải từ 1 đến 300 giây.");
    double threshold =
        b.get("threshold") == null ? 30 : Double.parseDouble(b.get("threshold").toString());
    need(
        Double.isFinite(threshold) && threshold >= 0 && threshold <= 100,
        "Ngưỡng phải từ 0 đến 100.");
    boolean enabled = Boolean.TRUE.equals(b.get("enabled"));
    authorizeCommand(r, z, device, b);
    z.last = System.currentTimeMillis();
    if (!Boolean.TRUE.equals(d.get("online"))) {
      log(z.user, area, device, action, "Thiết bị mô phỏng đang mất kết nối", "FAILED");
      throw new Fault(409, "Thiết bị đang offline. Lệnh chưa được thực hiện.");
    }
    long logId =
        db.queryForObject(
            "INSERT INTO action_logs(user_id,area_id,device_id,action,detail,status)"
                + " VALUES(?,?,?,?,?,'SENT') RETURNING id",
            Long.class,
            z.user,
            area,
            device,
            action,
            action.equals("IRRIGATE") ? seconds + " giây" : "Yêu cầu từ kiosk");
    try {
      mqtt.send(device, area, logId, action, seconds, threshold, enabled);
    } catch (RuntimeException error) {
      db.update(
          "UPDATE action_logs SET status='FAILED',detail='MQTT unavailable',completed_at=now()"
              + " WHERE id=?",
          logId);
      throw error;
    }
    return Map.of("id", logId, "status", "SENT");
  }

  void authorizeCommand(HttpServletRequest r, Session z, long device, Map<String, Object> b) {
    String nonce = text(b, "requestId", 80);
    need(nonce.matches("[a-zA-Z0-9-]{16,80}"), "Mã lệnh không hợp lệ.");
    if (z.role.equals("NV")) {
      String cid = s(b, "challengeId");
      var rows =
          db.queryForList(
              "SELECT * FROM security_challenges WHERE id=? AND user_id=? AND expires_at>now()",
              cid,
              z.user);
      if (rows.isEmpty()) throw new Fault(403, "Xác thực thao tác đã hết hạn hoặc đã sử dụng.");
      var c = rows.getFirst();
      var keys = db.queryForList("SELECT public_key FROM biometric_keys WHERE user_id=?", z.user);
      boolean valid =
          !keys.isEmpty()
              && c.get("intent_hash").equals(CommandProof.sha256(CommandProof.intent(device, b)))
              && c.get("session_hash")
                  .equals(CommandProof.sha256(Objects.toString(r.getHeader("Authorization"), "")))
              && CommandProof.verify(
                  keys.getFirst().get("public_key").toString(),
                  c.get("payload").toString(),
                  s(b, "signature"));
      if (!valid) throw new Fault(403, "Bằng chứng mật mã không hợp lệ.");
      if (db.update("DELETE FROM security_challenges WHERE id=? AND expires_at>now()", cid) != 1)
        throw new Fault(409, "Bằng chứng đã được sử dụng.");
    }
    if (db.update("INSERT INTO command_nonces(id) VALUES(?) ON CONFLICT DO NOTHING", nonce) != 1)
      throw new Fault(409, "Lệnh đã được gửi; từ chối phát lại.");
  }

  @Scheduled(fixedDelay = 10000)
  public void sample() {
    if (System.getenv("AGRI_MQTT_URI") != null) return;
    for (var sensor : db.queryForList("SELECT * FROM sensors")) {
      String type = sensor.get("type").toString();
      double base =
          switch (type) {
            case "TEMP" -> 28;
            case "HUMIDITY" -> 71;
            case "SOIL" -> 43;
            default -> 680;
          };
      double v =
          Math.round(
                  (base
                          + Math.sin(System.currentTimeMillis() / 45000.0 + num(sensor.get("id")))
                              * (type.equals("LIGHT") ? 90 : 4))
                      * 10)
              / 10.0;
      db.update("INSERT INTO sensor_readings(sensor_id,value) VALUES(?,?)", sensor.get("id"), v);
    }
    db.update("DELETE FROM sensor_readings WHERE measured_at<now()-interval '7 days'");
  }

  @GetMapping("/health")
  Object health() {
    return Map.of(
        "status",
        "UP",
        "database",
        db.queryForObject("SELECT version()", String.class).split(" on ")[0],
        "mode",
        System.getenv("AGRI_MQTT_URI") == null
            ? "VIEW_ONLY_NO_MQTT"
            : "SECURITY_MQTT_VIRTUAL_DEVICES",
        "farm",
        "Nông trại An Nhiên");
  }
}
