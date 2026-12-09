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
  final JdbcTemplate db;
  final Vault vault;
  final CardGateway gateway;
  final HardwareGateway hardware;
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

  public Api(
      JdbcTemplate d,
      Vault v,
      CardGateway g,
      HardwareGateway hw,
      PlatformTransactionManager tm) {
    db = d;
    vault = v;
    gateway = g;
    hardware = hw;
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
    return session(key, expected);
  }

  private Session session(String key, String expected) {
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
      tx.executeWithoutResult(
          t -> {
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
      db.update(
          "INSERT INTO app_users(username,password_hash,full_name,role) VALUES(?,?,?,'NV')",
          "nv01",
          passwords.encode("NhanVien@2026"),
          "Nguyễn Minh An");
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
    // Before deadlines were persisted, a successful IRRIGATE log no longer held its duration.
    // End such an interrupted cycle on upgrade; a manual ON has no deadline.
    db.update("""
        UPDATE devices d SET irrigation_ends_at = (
          SELECT CASE l.action
            WHEN 'IRRIGATE' THEN statement_timestamp()
            WHEN 'AUTO_START' THEN l.completed_at + d.duration * interval '1 second'
          END
          FROM action_logs l WHERE l.device_id=d.id AND l.status='SUCCESS'
            AND l.action IN ('ON','OFF','IRRIGATE','AUTO','IRRIGATION_END','AUTO_START','AUTO_END')
          ORDER BY l.completed_at DESC NULLS LAST, l.id DESC LIMIT 1
        ) WHERE d.type='PUMP' AND d.state AND d.irrigation_ends_at IS NULL
        """);
    finishDueIrrigation();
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
    var rows = db.queryForList(
        "SELECT * FROM app_users WHERE username=? AND deleted_at IS NULL", s(b, "username"));
    if (rows.isEmpty()
        || !passwords.matches(s(b, "password"), rows.getFirst().get("password_hash").toString()))
      throw new Fault(401, "Tài khoản hoặc mật khẩu không đúng.");
    var u = rows.getFirst();
    if (!Boolean.TRUE.equals(u.get("active"))) throw new Fault(403, "Tài khoản đã bị khóa.");
    String role = u.get("role").toString();
    String key = token(new Session(num(u.get("id")), 0, role));
    var result = new HashMap<String, Object>(Map.of("token", key, "role", role, "name", u.get("full_name")));
    if ("NV".equals(role) && Boolean.TRUE.equals(b.get("sensorWidget"))) {
      result.put("widgetAccess", vault.encrypt("sensor-widget/" + key));
      result.put("userId", u.get("id"));
    }
    return result;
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

  private List<Map<String, Object>> visibleAreas(Session z) {
    return z == null
            ? db.queryForList("SELECT * FROM areas WHERE active ORDER BY id")
            : db.queryForList(
                "SELECT DISTINCT a.* FROM areas a JOIN permission_entries p ON p.area_id=a.id JOIN"
                    + " app_users u ON u.group_id=p.group_id WHERE u.id=? AND a.active ORDER BY"
                    + " a.id",
                z.user);
  }

  private List<Map<String, Object>> latestReadings(long area) {
    return db.queryForList(
        "SELECT s.id,s.type,s.unit,x.value,x.measured_at FROM sensors s LEFT JOIN LATERAL"
            + " (SELECT value,measured_at FROM sensor_readings WHERE sensor_id=s.id ORDER BY"
            + " measured_at DESC LIMIT 1)x ON true WHERE s.area_id=? ORDER BY s.id", area);
  }

  @GetMapping("/employee/widget/areas")
  Object widgetAreas(HttpServletRequest r) {
    String auth = Objects.toString(r.getHeader("Authorization"), "");
    String prefix = "sensor-widget/";
    if (!auth.startsWith("Bearer ") || auth.length() > 512) throw new Fault(401, "Vui lòng đăng nhập lại.");
    String grant;
    try {
      grant = vault.decrypt(auth.substring(7));
    } catch (IllegalStateException invalid) {
      throw new Fault(401, "Vui lòng đăng nhập lại.");
    }
    if (!grant.startsWith(prefix)) throw new Fault(401, "Vui lòng đăng nhập lại.");
    Session employee = session(grant.substring(prefix.length()), "NV");
    return visibleAreas(employee).stream().map(a -> Map.of(
        "id", a.get("id"), "name", a.get("name"), "readings", latestReadings(num(a.get("id"))))).toList();
  }

  Object areas(Session z) {
    var list = visibleAreas(z);
    for (var a : list) {
      long n = num(a.get("id"));
      a.put("devices", db.queryForList("SELECT * FROM devices WHERE area_id=? ORDER BY id", n));
      a.put("readings", latestReadings(n));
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
                "SELECT count(*) FROM card_requests r JOIN app_users u ON u.id=r.user_id"
                    + " WHERE r.cccd=? AND r.user_id<>? AND u.deleted_at IS NULL"
                    + " AND r.status NOT IN ('REJECTED','REVISION')",
                Long.class,
                cccd,
                z.user)
            == 0,
        "CCCD đã được sử dụng.");
    return tx.execute(
        t -> {
          lockCurrentUser(z.user);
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
        db.queryForObject("SELECT count(*) FROM app_users WHERE role='NV' AND deleted_at IS NULL", Long.class),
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
            + " group_name FROM app_users u LEFT JOIN permission_groups g ON g.id=u.group_id"
            + " WHERE u.deleted_at IS NULL ORDER BY u.id");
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
    var u = one("SELECT role FROM app_users WHERE id=? AND deleted_at IS NULL", uid);
    need(!u.get("role").equals("ADMIN"), "Không sửa quản trị viên tại đây.");
    Long group = b.get("groupId") == null ? null : id(b, "groupId");
    if (group != null) one("SELECT id FROM permission_groups WHERE id=?", group);
    boolean active = Boolean.TRUE.equals(b.get("active"));
    if (db.update("UPDATE app_users SET active=?,group_id=? WHERE id=? AND deleted_at IS NULL",
            active, group, uid) == 0)
      throw new Fault(404, "Không tìm thấy nhân viên.");
    if (!active) sessions.entrySet().removeIf(e -> e.getValue().user == uid);
    log(z.user, null, null, "USER_UPDATE", "Tài khoản #" + uid, "SUCCESS");
    return Map.of("ok", true);
  }

  private Map<String, Object> lockCurrentUser(long uid) {
    return one("SELECT role,username FROM app_users WHERE id=? AND deleted_at IS NULL FOR NO KEY UPDATE", uid);
  }

  @DeleteMapping("/admin/users/{uid}")
  Object deleteUser(HttpServletRequest r, @PathVariable long uid) {
    Session admin = session(r, "ADMIN");
    tx.executeWithoutResult(t -> {
      var user = lockCurrentUser(uid);
      if (!"NV".equals(user.get("role"))) throw new Fault(403, "Không thể xóa quản trị viên.");
      db.update("UPDATE app_users SET deleted_at=now(),active=false,group_id=NULL WHERE id=?", uid);
      db.update("UPDATE cards SET status='REVOKED' WHERE user_id=?"
          + " AND status IN ('ACTIVE','LOCKED','PIN_BLOCKED','PROVISIONING')", uid);
      db.update("UPDATE card_requests SET status='REJECTED',note=?,reviewer_id=?,updated_at=now()"
          + " WHERE user_id=? AND status IN ('PENDING','REVISION','FAILED','PROVISIONING')",
          "Đã đóng do xóa tài khoản nhân viên.", admin.user, uid);
      log(admin.user, null, null, "USER_DELETE", user.get("username") + " (#" + uid + ")", "SUCCESS");
    });
    sessions.entrySet().removeIf(e -> e.getValue().user == uid);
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
    return tx.execute(
        t -> {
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
        tx.execute(
            t -> {
              lockCurrentUser(user);
              need(db.update(
                      "UPDATE card_requests SET status='PROVISIONING',reviewer_id=?,updated_at=now()"
                          + " WHERE id=? AND status IN ('PENDING','FAILED')", z.user, rid) == 1,
                  "Yêu cầu đã được xử lý.");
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
      String image =
          HexFormat.of()
              .formatHex(Base64.getDecoder().decode(photo.substring(photo.indexOf(',') + 1)));
      String[] provisioned = gateway.call(
          "PROVISION",
          aid,
          vault.decrypt(req.get("pin_cipher").toString()),
          HexFormat.of().formatHex(profile.getBytes(StandardCharsets.US_ASCII)),
          image);
      tx.executeWithoutResult(
          t -> {
            lockCurrentUser(user);
            db.update("UPDATE cards SET status='ACTIVE',crypto_version=2,rsa_public_key=? WHERE id=?", provisioned[3], card);
            db.update(
                "UPDATE card_requests SET status='ISSUED',note='',updated_at=now() WHERE id=?",
                rid);
            db.update("UPDATE app_users SET group_id=? WHERE id=?", group, user);
            log(z.user, null, null, "CARD_ISSUE", serial, "SUCCESS");
          });
      return Map.of("serial", serial, "id", card);
    } catch (Exception e) {
      db.update("UPDATE cards SET status='FAILED' WHERE id=? AND status='PROVISIONING'", card);
      db.update(
          "UPDATE card_requests SET status='FAILED',note='Ghi thẻ chưa hoàn tất. Admin có thể thử"
              + " lại.',updated_at=now() WHERE id=? AND status='PROVISIONING'",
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
            + " c.id,c.user_id,c.serial,c.aid,c.status,c.photo,c.profile_ascii,c.issued_at,c.crypto_version,u.full_name"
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
    need(db.update("UPDATE cards SET status=? WHERE id=? AND status=?", status, cid, c.get("status")) == 1,
        "Trạng thái thẻ đã thay đổi. Vui lòng làm mới.");
    sessions.entrySet().removeIf(e -> e.getValue().card == cid);
    log(z.user, null, null, "CARD_" + status, c.get("serial").toString(), "SUCCESS");
    return Map.of("ok", true);
  }

  @PostMapping("/admin/cards/{cid}/read")
  synchronized Object readCard(HttpServletRequest r, @PathVariable long cid) {
    session(r, "ADMIN");
    String[] result = readWithStoredPin(cid, "READ");
    return Map.of(
        "profile",
        new String(HexFormat.of().parseHex(result[1]), StandardCharsets.US_ASCII),
        "photo",
        "data:image/jpeg;base64,"
            + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(result[2])),
        "source",
        "Oracle Java Card Simulator · APDU");
  }

  private String[] cardCall(
      Map<String, Object> c, String operation, String pin, String extra, String photo) {
    requireCrypto(c);
    return gateway.call(
        operation, c.get("aid").toString(), pin, extra, photo, c.get("rsa_public_key").toString());
  }

  private void requireCrypto(Map<String, Object> c) {
    need(
        Objects.equals(c.get("crypto_version"), 2) && c.get("rsa_public_key") != null,
        "Thẻ cũ chưa có AES/RSA. Thu hồi và cấp lại thẻ.");
  }

  // Caller holds the card row lock until both DB copies and the pending change commit.
  private void saveConfirmedPin(Map<String, Object> c, String encrypted) {
    db.update("UPDATE cards SET pin_cipher=?,pending_pin_cipher=NULL WHERE id=?", encrypted, c.get("id"));
    db.update("UPDATE card_requests SET pin_cipher=? WHERE id=?", encrypted, c.get("request_id"));
  }

  private void verifyProfile(Map<String, Object> c, String[] result) {
    String profile = new String(HexFormat.of().parseHex(result[1]), StandardCharsets.US_ASCII);
    need(profile.equals(c.get("profile_ascii")), "Danh tính trên thẻ không khớp hồ sơ.");
  }

  private String[] readWithStoredPin(long card, String operation) {
    return tx.execute(t -> {
      var c = one("SELECT * FROM cards WHERE id=? FOR UPDATE", card);
      need(c.get("status").equals("ACTIVE"), "Chỉ đọc thẻ đang hoạt động.");
      String pending = (String) c.get("pending_pin_cipher");
      if (pending == null)
        return cardCall(c, operation, vault.decrypt((String) c.get("pin_cipher")), "", "");
      String[] result = cardCall(c, operation + "_PENDING", vault.decrypt(pending), "", "");
      verifyProfile(c, result);
      saveConfirmedPin(c, pending);
      log(0, null, null, "PIN_SYNC", (String) c.get("serial"), "SUCCESS");
      return result;
    });
  }

  @PostMapping("/admin/cards/{cid}/crypto")
  synchronized Object inspectCrypto(HttpServletRequest r, @PathVariable long cid) {
    Session z = session(r, "ADMIN");
    var c = one("SELECT * FROM cards WHERE id=?", cid);
    need(c.get("status").equals("ACTIVE"), "Chỉ kiểm tra thẻ đang hoạt động.");
    requireCrypto(c);
    byte[] challenge = CardRsa.challenge();
    String[] proof =
        gateway.call("PROVE", c.get("aid").toString(), "", HexFormat.of().formatHex(challenge), "");
    byte[] signature = HexFormat.of().parseHex(proof[1]);
    boolean verified = CardRsa.verify(c.get("rsa_public_key").toString(), challenge, signature);
    log(
        z.user,
        null,
        null,
        "CARD_RSA_VERIFY",
        c.get("serial").toString(),
        verified ? "SUCCESS" : "REJECTED");
    if (!verified) throw new Fault(401, "RSA: thẻ không khớp khóa công khai đã đăng ký.");
    String[] data = readWithStoredPin(cid, "INSPECT");
    return Map.ofEntries(
        Map.entry("aid", c.get("aid")),
        Map.entry("serial", c.get("serial")),
        Map.entry("rsaVerified", true),
        Map.entry("challenge", HexFormat.of().formatHex(challenge)),
        Map.entry("signature", proof[1]),
        Map.entry("publicKey", c.get("rsa_public_key")),
        Map.entry("algorithm", "AES-256-GCM / RSA-2048 SHA-256 PKCS#1 v1.5"),
        Map.entry(
            "profile", new String(HexFormat.of().parseHex(data[1]), StandardCharsets.US_ASCII)),
        Map.entry(
            "photo",
            "data:image/jpeg;base64,"
                + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(data[2]))),
        Map.entry("profileRecord", data[3]),
        Map.entry("photoRecord", data[4]),
        Map.entry("source", "Oracle Java Card Simulator / APDU"));
  }

  @GetMapping("/kiosk/cards")
  Object kioskCards() {
    return db.queryForList(
        "SELECT c.id,c.serial,u.full_name FROM cards c JOIN app_users u ON u.id=c.user_id WHERE"
            + " c.status='ACTIVE' AND u.active ORDER BY c.id");
  }

  @PostMapping("/kiosk/login")
  synchronized Object kioskLogin(@RequestBody Map<String, Object> b) {
    long card = id(b, "cardId");
    String pin = pin(b, "pin");
    var login = tx.execute(t -> verifyKioskCard(card, pin));
    if (login.rejection() != null) throw login.rejection();
    var c = login.card();
    long uid = num(c.get("user_id"));
    Session z = new Session(uid, card, "KIOSK");
    log(uid, null, null, "CARD_LOGIN", c.get("serial").toString(), "SUCCESS");
    return Map.of(
        "token", token(z), "name", c.get("full_name"), "photo", c.get("photo"),
        "serial", c.get("serial"), "expiresAt", z.last + 135000);
  }

  // Commit failed-attempt auditing and PIN_BLOCKED before returning a rejection to the kiosk.
  private record CardLogin(Map<String, Object> card, Fault rejection) {}

  private CardLogin verifyKioskCard(long card, String pin) {
    var c =
        one(
            "SELECT c.*,u.active,u.full_name FROM cards c JOIN app_users u ON u.id=c.user_id WHERE"
                + " c.id=? FOR UPDATE OF c",
            card);
    need(
        c.get("status").equals("ACTIVE") && Boolean.TRUE.equals(c.get("active")),
        "Thẻ hoặc tài khoản không hoạt động.");
    String[] result;
    try {
      result = cardCall(c, "VERIFY", pin, "", "");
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
      return new CardLogin(c, e);
    }
    verifyProfile(c, result);
    if (c.get("pending_pin_cipher") != null || !pin.equals(vault.decrypt((String) c.get("pin_cipher")))) {
      // A successful card login also repairs a stale PIN left by an older backend.
      saveConfirmedPin(c, vault.encrypt(pin));
      log(0, null, null, "PIN_SYNC", (String) c.get("serial"), "SUCCESS");
    }
    return new CardLogin(c, null);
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
  synchronized Object changePin(HttpServletRequest r, @RequestBody Map<String, Object> b) {
    Session z = session(r, "KIOSK");
    String old = pin(b, "oldPin"), fresh = pin(b, "newPin");
    need(!old.equals(fresh), "PIN mới phải khác PIN hiện tại.");
    // Commit the intent BEFORE issuing CHANGE. A crash during the following transaction
    // leaves the old confirmed PIN and the encrypted candidate available for reconciliation.
    String encrypted = vault.encrypt(fresh);
    if (db.update("UPDATE cards SET pending_pin_cipher=? WHERE id=? AND status='ACTIVE' "
        + "AND pending_pin_cipher IS NULL", encrypted, z.card) != 1)
      throw new Fault(409, "Vui lòng đăng nhập lại tại kiosk để xác nhận PIN hiện tại.");
    Fault failure = tx.execute(t -> {
      var c = one("SELECT * FROM cards WHERE id=? FOR UPDATE", z.card);
      if (!encrypted.equals(c.get("pending_pin_cipher")) || !"ACTIVE".equals(c.get("status")))
        throw new Fault(409, "Trạng thái thẻ đã thay đổi. Vui lòng đăng nhập lại.");
      try {
        cardCall(c, "CHANGE", old, HexFormat.of().formatHex(fresh.getBytes(StandardCharsets.US_ASCII)), "");
      } catch (Fault e) {
        // Transport failures have an unknown outcome. Keep the pending PIN in that case.
        if (e.status == 503) {
          log(z.user, null, null, "PIN_CHANGE_PENDING", (String) c.get("serial"), "PENDING");
          return new Fault(503, "Chưa xác nhận được kết quả đổi PIN. Khi có kết nối, "
              + "hãy đăng nhập lại tại kiosk bằng PIN hiện tại.");
        }
        db.update("UPDATE cards SET pending_pin_cipher=NULL WHERE id=?", z.card);
        if (e.status == 423) {
          db.update("UPDATE cards SET status='PIN_BLOCKED' WHERE id=?", z.card);
          sessions.entrySet().removeIf(entry -> entry.getValue().card == z.card);
        }
        log(z.user, null, null, "PIN_CHANGE_FAILED", "Thẻ từ chối đổi PIN", "REJECTED");
        return e;
      }
      saveConfirmedPin(c, encrypted);
      log(z.user, null, null, "PIN_CHANGE", "Đổi PIN thành công", "SUCCESS");
      return null;
    });
    if (failure != null) throw failure;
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
    return tx.execute(
        t -> {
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

  @PostMapping("/kiosk/devices/{device}/command")
  Object command(
      HttpServletRequest r, @PathVariable long device, @RequestBody Map<String, Object> b) {
    Session z = session(r, "KIOSK");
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
    String hwId =
        hardware != null && hardware.isConnected() ? hardware.getDeviceIdForArea(area) : null;
    if (hwId != null) {
      String type = String.valueOf(d.get("type"));
      try {
        switch (action) {
          case "ON" -> {
            if ("PUMP".equals(type)) hardware.sendPumpCommand(hwId, true);
            else hardware.sendLightCommand(hwId, true);
          }
          case "OFF" -> {
            if ("PUMP".equals(type)) hardware.sendPumpCommand(hwId, false);
            else hardware.sendLightCommand(hwId, false);
          }
          case "IRRIGATE" -> hardware.sendIrrigateCommand(hwId, seconds);
          case "AUTO" -> hardware.updateAutoModeConfig(hwId, enabled, threshold, seconds, 3600);
        }
      } catch (Exception e) {
        db.update(
            "UPDATE action_logs SET status='FAILED',detail=?,completed_at=now() WHERE id=?",
            "Lỗi gửi lệnh MQTT: " + e.getMessage(),
            logId);
        throw new Fault(502, "Không gửi được lệnh tới phần cứng qua MQTT.");
      }
    }
    executor.schedule(
        () -> {
          try {
            tx.executeWithoutResult(t -> applyCommand(device, logId, action, seconds, threshold, enabled));
          } catch (Exception e) {
            db.update(
                "UPDATE action_logs SET status='FAILED',completed_at=now() WHERE id=?", logId);
          }
        },
        1200,
        TimeUnit.MILLISECONDS);
    return Map.of("id", logId, "status", "SENT");
  }

  private void applyCommand(long device, long logId, String action, int seconds, double threshold,
      boolean enabled) {
    if (!db.queryForObject("SELECT online FROM devices WHERE id=? FOR UPDATE", Boolean.class, device)) {
      db.update("UPDATE action_logs SET status='FAILED',detail='Mất kết nối trước khi thực thi',"
          + "completed_at=now() WHERE id=?", logId);
      return;
    }
    if (db.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM action_logs WHERE device_id=? AND id>?
          AND action IN ('ON','OFF','IRRIGATE','AUTO') AND status IN ('SENT','SUCCESS'))
        """, Boolean.class, device, logId)) {
      db.update("UPDATE action_logs SET status='SUPERSEDED',detail='Được thay thế bởi lệnh mới',"
          + "completed_at=now() WHERE id=?", logId);
      return;
    }
    switch (action) {
      case "AUTO" -> db.update("""
          UPDATE devices SET auto_enabled=?,threshold=?,duration=?,state=false,irrigation_ends_at=NULL
          WHERE id=?
          """, enabled, threshold, seconds, device);
      case "IRRIGATE" -> db.update("""
          UPDATE devices SET state=true,auto_enabled=false,
            irrigation_ends_at=statement_timestamp() + ? * interval '1 second' WHERE id=?
          """, seconds, device);
      default -> db.update("UPDATE devices SET state=?,auto_enabled=false,irrigation_ends_at=NULL WHERE id=?",
          action.equals("ON"), device);
    }
    Long areaId = db.queryForObject("SELECT area_id FROM devices WHERE id=?", Long.class, device);
    String ackDetail =
        areaId != null && hardware != null && hardware.isAreaBound(areaId)
            ? "Thiết bị phần cứng MQTT xác nhận"
            : "Thiết bị ảo xác nhận";
    db.update(
        "UPDATE action_logs SET status='SUCCESS',detail=?,completed_at=statement_timestamp()"
            + " WHERE id=?",
        ackDetail,
        logId);
  }

  @Scheduled(fixedDelay = 250)
  public void finishDueIrrigation() {
    db.update("""
        WITH finished AS (
          UPDATE devices SET state=false, irrigation_ends_at=NULL
          WHERE irrigation_ends_at <= statement_timestamp()
          RETURNING area_id, id, auto_enabled
        )
        INSERT INTO action_logs(area_id,device_id,action,detail,status,completed_at)
        SELECT area_id, id,
          CASE WHEN auto_enabled THEN 'AUTO_END' ELSE 'IRRIGATION_END' END,
          CASE WHEN auto_enabled THEN 'Kết thúc chu kỳ tưới tự động' ELSE 'Hết thời gian tưới' END,
          'SUCCESS', statement_timestamp() FROM finished
        """);
  }

  @Scheduled(fixedDelay = 10000)
  public void sample() {
    for (var sensor : db.queryForList("SELECT * FROM sensors")) {
      if (hardware != null && hardware.isAreaBound(num(sensor.get("area_id")))) {
        continue;
      }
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

  @Scheduled(fixedDelay = 15000)
  public void autoWater() {
    db.update("""
        WITH started AS (
          UPDATE devices d SET state=true,
            irrigation_ends_at=statement_timestamp() + d.duration * interval '1 second'
          FROM sensors s
          WHERE s.area_id=d.area_id AND s.type='SOIL' AND d.type='PUMP'
            AND d.auto_enabled AND d.online AND NOT d.state
            AND (SELECT r.value FROM sensor_readings r WHERE r.sensor_id=s.id
                 ORDER BY r.measured_at DESC LIMIT 1) < d.threshold
          RETURNING d.area_id, d.id
        )
        INSERT INTO action_logs(area_id,device_id,action,detail,status,completed_at)
        SELECT area_id,id,'AUTO_START','Độ ẩm dưới ngưỡng','SUCCESS',statement_timestamp() FROM started
        """);
  }

  @GetMapping("/health")
  Object health() {
    return Map.of(
        "status",
        "UP",
        "database",
        db.queryForObject("SELECT version()", String.class).split(" on ")[0],
        "mode",
        hardware != null && hardware.isConnected() ? "MQTT" : "VIRTUAL",
        "mqttConnected",
        hardware != null && hardware.isConnected(),
        "farm",
        "Trang trại An Nhiên");
  }
}
