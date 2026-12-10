import React, { useState, useEffect } from "react";
import {
  Sprout,
  ArrowRight,
  CreditCard,
  ShieldCheck,
  ChevronRight,
  LogOut,
  Lock,
  Monitor,
  LayoutDashboard,
  User,
  Camera,
  Upload,
} from "lucide-react";
import {
  api,
  Badge,
  Button,
  Field,
  PasswordField,
  Empty,
  Modal,
  Brand,
  actions,
  labels,
  fmt,
} from "./shared";
async function compress(file) {
  if (!file || !file.type.startsWith("image/"))
    throw Error("Vui lòng chọn tệp ảnh.");
  if (file.size > 10 * 1024 * 1024) throw Error("Ảnh gốc tối đa 10 MB.");
  const image = await createImageBitmap(file);
  const canvas = document.createElement("canvas");
  canvas.width = 160;
  canvas.height = 200;
  const c = canvas.getContext("2d");
  c.fillStyle = "#eef3ed";
  c.fillRect(0, 0, 160, 200);
  const scale = Math.max(160 / image.width, 200 / image.height);
  c.drawImage(
    image,
    (160 - image.width * scale) / 2,
    (200 - image.height * scale) / 2,
    image.width * scale,
    image.height * scale,
  );
  image.close();
  for (let q = 0.85; q >= 0.15; q -= 0.1) {
    const data = canvas.toDataURL("image/jpeg", q);
    if (atob(data.split(",")[1]).length <= 12288) return data;
  }
  throw Error("Ảnh quá nhiều chi tiết. Vui lòng chọn ảnh khác.");
}
export default function Employee({ user, logout, notify, run }) {
  const [page, setPage] = useState("home"),
    [data, setData] = useState(null),
    [form, setForm] = useState(false),
    [photo, setPhoto] = useState(""),
    [busy, setBusy] = useState(false);
  const load = () => run(async () => setData(await api("/employee/overview")));
  useEffect(() => {
    load();
    const t = setInterval(load, 10000);
    return () => clearInterval(t);
  }, []);
  const req = data?.requests[0],
    card = data?.cards.find((c) =>
      ["ACTIVE", "LOCKED", "PIN_BLOCKED"].includes(c.status),
    );
  const canRequest =
    !card && !["PENDING", "PROVISIONING", "FAILED"].includes(req?.status);
  async function submit(e) {
    e.preventDefault();
    const f = Object.fromEntries(new FormData(e.target));
    if (f.pin !== f.confirmPin)
      return notify("Hai mã PIN chưa trùng nhau.", true);
    if (!photo) return notify("Vui lòng chọn ảnh chân dung.", true);
    setBusy(true);
    await run(async () => {
      await api("/employee/requests", "POST", { ...f, photo });
      notify("Đã gửi yêu cầu cấp thẻ.");
      setForm(false);
      setPhoto("");
      await load();
    });
    setBusy(false);
  }
  return (
    <div className="employee-shell">
      <header className="employee-header">
        <Brand />
        <span className="avatar pale">{user.name?.slice(0, 1)}</span>
      </header>
      <main className="employee-main">
        <div className="employee-greeting">
          <span className="eyebrow">KHÔNG GIAN NHÂN VIÊN</span>
          <h1>
            {page === "account" ? (
              "Tài khoản của tôi"
            ) : page === "card" ? (
              "Thẻ của tôi"
            ) : (
              <>
                Xin chào,
                <br />
                {user.name?.split(" ").slice(-2).join(" ")}{" "}
                <span className="leaf-wave">✦</span>
              </>
            )}
          </h1>
          <p className="muted">
            Một kết nối nhỏ, cùng chăm sóc trang trại xanh.
          </p>
        </div>
        {!data ? (
          <div className="loading-panel">Đang tải hồ sơ…</div>
        ) : (
          <>
            {page === "home" && (
              <>
                <section className="employee-hero">
                  <div>
                    <span className="eyebrow">THẺ NHÂN VIÊN</span>
                    <h2>
                      {card
                        ? "Sẵn sàng cho ngày mới."
                        : req
                          ? labels[req.status]
                          : "Bắt đầu hành trình xanh."}
                    </h2>
                    <p>
                      {card
                        ? "Mang danh tính của bạn đến kiosk để kết nối với trang trại."
                        : req?.status === "REVISION"
                          ? req.note
                          : req?.status === "REJECTED"
                            ? req.note
                            : req
                              ? "Yêu cầu đã được ghi nhận. Bạn có thể theo dõi tiến trình bên dưới."
                              : "Gửi hồ sơ để được cấp thẻ và quyền làm việc tại trang trại."}
                    </p>
                    {canRequest && (
                      <Button
                        onClick={() => {
                          setForm(true);
                          setPhoto("");
                        }}
                      >
                        Yêu cầu cấp thẻ <ArrowRight size={17} />
                      </Button>
                    )}
                    {card && (
                      <Button onClick={() => setPage("card")}>
                        Xem thẻ của tôi <CreditCard size={17} />
                      </Button>
                    )}
                  </div>
                  <Sprout size={95} />
                </section>
                {req && (
                  <section className="panel request-progress">
                    <div className="panel-heading">
                      <h2>Tiến trình cấp thẻ</h2>
                      <Badge status={req.status} />
                    </div>
                    <div className="steps">
                      {["Gửi hồ sơ", "Admin duyệt", "Ghi thẻ", "Hoàn tất"].map(
                        (name, i) => (
                          <div
                            key={name}
                            className={
                              req.status === "ISSUED" || i === 0 ? "done" : ""
                            }
                          >
                            <span>
                              {req.status === "ISSUED" || i === 0 ? "✓" : i + 1}
                            </span>
                            <small>{name}</small>
                          </div>
                        ),
                      )}
                    </div>
                    <p className="muted">
                      Gửi lúc {fmt(req.created_at)}
                      {req.note && " · " + req.note}
                    </p>
                  </section>
                )}
                <section className="panel employee-help">
                  <ShieldCheck />
                  <div>
                    <h3>Mật khẩu và PIN khác nhau</h3>
                    <p>
                      Mật khẩu đăng nhập app. PIN 4–8 chữ số dùng với thẻ tại
                      kiosk và có thể đổi sau.
                    </p>
                  </div>
                </section>
                <div className="section-title">
                  <h2>Khu vực được cấp</h2>
                  <span>{data.areas.length} area</span>
                </div>
                {data.areas.length ? (
                  data.areas.map((a) => (
                    <div className="panel employee-area" key={a.id}>
                      <span className="area-symbol">
                        <Sprout />
                      </span>
                      <div>
                        <strong>{a.name}</strong>
                        <small>
                          {a.permissions
                            .map((p) => actions[p.action])
                            .join(" · ")}
                        </small>
                      </div>
                      <ChevronRight size={18} />
                    </div>
                  ))
                ) : (
                  <Empty
                    title="Chưa có khu vực"
                    text="Admin sẽ gán bộ quyền khi duyệt và cấp thẻ."
                  />
                )}
              </>
            )}
            {page === "card" &&
              (card ? (
                <>
                  <div className="personal-card">
                    <div className="card-brand">
                      <Sprout /> AGRICARD <Badge status={card.status} />
                    </div>
                    <img src={card.photo} />
                    <span>THẺ NHÂN VIÊN</span>
                    <h2>{user.name}</h2>
                    <p>{card.serial}</p>
                    <footer>AN NHIÊN FARM · JAVA CARD</footer>
                  </div>
                  <div className="panel">
                    <h3>Thông tin thẻ</h3>
                    <dl>
                      <dt>Ngày cấp</dt>
                      <dd>{fmt(card.issued_at)}</dd>
                      <dt>Trạng thái</dt>
                      <dd>
                        <Badge status={card.status} />
                      </dd>
                      <dt>Mã thẻ</dt>
                      <dd>{card.serial}</dd>
                    </dl>
                    <p className="info-note">
                      <Monitor size={18} />
                      Đổi PIN tại kiosk sau khi kết nối thẻ và xác thực. Quên
                      PIN hoặc bị khóa: liên hệ admin để thu hồi và cấp lại.
                    </p>
                  </div>
                </>
              ) : (
                <Empty
                  title="Bạn chưa có thẻ hoạt động"
                  text="Gửi yêu cầu từ Trang chủ và chờ admin cấp thẻ."
                  icon={CreditCard}
                />
              ))}
            {page === "account" && (
              <section className="panel">
                <h2>Đổi mật khẩu tài khoản</h2>
                <form
                  onSubmit={async (e) => {
                    e.preventDefault();
                    const form = e.currentTarget;
                    const { oldPassword, newPassword, confirmPassword } =
                      Object.fromEntries(new FormData(form));
                    if (confirmPassword !== newPassword) {
                      form.elements.confirmPassword.focus();
                      return notify("Mật khẩu xác nhận chưa khớp.", true);
                    }
                    setBusy(true);
                    const ok = await run(() =>
                      api("/me/password", "POST", { oldPassword, newPassword }),
                    );
                    setBusy(false);
                    if (ok) {
                      notify("Đã đổi mật khẩu");
                      form.reset();
                    }
                  }}
                >
                  <PasswordField
                    label="Mật khẩu hiện tại"
                    name="oldPassword"
                    autoComplete="current-password"
                    required
                  />
                  <PasswordField
                    label="Mật khẩu mới"
                    name="newPassword"
                    autoComplete="new-password"
                    minLength={8}
                    required
                  />
                  <PasswordField
                    label="Xác nhận mật khẩu mới"
                    name="confirmPassword"
                    autoComplete="new-password"
                    required
                  />
                  <Button type="submit" disabled={busy} variant="full">
                    Lưu mật khẩu
                  </Button>
                </form>
                <Button variant="secondary full" onClick={logout}>
                  <LogOut size={18} />
                  Đăng xuất
                </Button>
              </section>
            )}
          </>
        )}
      </main>
      <nav className="bottom-nav">
        {[
          ["home", "Trang chủ", LayoutDashboard],
          ["card", "Thẻ của tôi", CreditCard],
          ["account", "Tài khoản", User],
        ].map(([k, l, I]) => (
          <button
            key={k}
            className={page === k ? "active" : ""}
            onClick={() => setPage(k)}
          >
            <I size={21} />
            {l}
          </button>
        ))}
      </nav>
      {form && (
        <Modal title="Yêu cầu cấp thẻ" onClose={() => !busy && setForm(false)}>
          <form onSubmit={submit}>
            <div className="photo-upload">
              {photo ? <img src={photo} /> : <Camera size={32} />}
              <label className="btn secondary small">
                <Upload size={16} />
                Chọn ảnh
                <input
                  type="file"
                  accept="image/*"
                  hidden
                  onChange={(e) =>
                    run(async () => setPhoto(await compress(e.target.files[0])))
                  }
                />
              </label>
              <small>
                Tự cắt ảnh 160 × 200, nén JPEG dưới 12 KB để lưu trên thẻ.
              </small>
            </div>
            <Field label="Họ và tên">
              <input
                name="fullName"
                required
                maxLength={80}
                defaultValue={req?.full_name || user.name}
              />
            </Field>
            <div className="form-grid">
              <Field label="Ngày sinh">
                <input
                  type="date"
                  name="dob"
                  required
                  max={new Date().toISOString().slice(0, 10)}
                  defaultValue={String(req?.dob || "").slice(0, 10)}
                />
              </Field>
              <Field label="CCCD">
                <input
                  name="cccd"
                  required
                  inputMode="numeric"
                  pattern="[0-9]{12}"
                  maxLength={12}
                  placeholder="12 chữ số"
                  defaultValue={req?.cccd}
                />
              </Field>
            </div>
            <div className="form-grid">
              <PasswordField
                label="PIN thẻ"
                name="pin"
                required
                inputMode="numeric"
                pattern="[0-9]{4,8}"
                maxLength={8}
                autoComplete="new-password"
              />
              <PasswordField
                label="Nhập lại PIN"
                name="confirmPin"
                required
                inputMode="numeric"
                pattern="[0-9]{4,8}"
                maxLength={8}
                autoComplete="new-password"
              />
            </div>
            <div className="info-note">
              <Lock size={18} />
              Đây là PIN chính thức của thẻ. Không hiển thị cho admin; được nạp
              cùng hồ sơ khi cấp thẻ.
            </div>
            <Button type="submit" disabled={busy} variant="full">
              {busy ? "Đang gửi…" : "Gửi yêu cầu cấp thẻ"}
              <ArrowRight size={17} />
            </Button>
          </form>
        </Modal>
      )}
    </div>
  );
}
