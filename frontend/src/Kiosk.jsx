import React, { useState, useEffect, useCallback, useRef } from "react";
import {
  Sprout,
  MapPin,
  KeyRound,
  LogOut,
  CreditCard,
  ArrowRight,
  CheckCircle2,
  Thermometer,
  Wind,
  Droplets,
  Sun,
  Lightbulb,
  Lock,
  Power,
  Settings,
  Clock,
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
  Logs,
  fmt,
} from "./shared";
const sensorNames = {
  TEMP: "Nhiệt độ",
  HUMIDITY: "Độ ẩm không khí",
  SOIL: "Độ ẩm đất",
  LIGHT: "Ánh sáng",
};
const sensorIcons = {
  TEMP: Thermometer,
  HUMIDITY: Wind,
  SOIL: Droplets,
  LIGHT: Sun,
};
function Sparkline({ rows, type }) {
  const points = rows
    .filter((r) => r.type === type)
    .slice(0, 30)
    .reverse()
    .map((r) => Number(r.value));
  if (points.length < 2)
    return <div className="chart-empty">Đang thu thập dữ liệu…</div>;
  const min = Math.min(...points) - 1,
    max = Math.max(...points) + 1;
  const line = points
    .map(
      (v, i) =>
        `${(i / (points.length - 1)) * 600},${110 - ((v - min) / (max - min)) * 90}`,
    )
    .join(" ");
  return (
    <svg className="sparkline" viewBox="0 0 600 130" preserveAspectRatio="none">
      <defs>
        <linearGradient id={"g" + type} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#15803d" stopOpacity=".22" />
          <stop offset="100%" stopColor="#15803d" stopOpacity="0" />
        </linearGradient>
      </defs>
      {[25, 65, 105].map((y) => (
        <line
          key={y}
          x1="0"
          x2="600"
          y1={y}
          y2={y}
          stroke="#e4ebe4"
          strokeDasharray="4 5"
        />
      ))}
      <polygon
        points={"0,130 " + line + " 600,130"}
        fill={"url(#g" + type + ")"}
      />
      <polyline
        points={line}
        fill="none"
        stroke="#15803d"
        strokeWidth="2.5"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
}
export default function Kiosk({ user, signed, logout, notify, run }) {
  const [metric, setMetric] = useState("SOIL"),
    [areas, setAreas] = useState([]),
    [selected, setSelected] = useState(null),
    [logs, setLogs] = useState([]),
    [readings, setReadings] = useState([]),
    [modal, setModal] = useState(null),
    [cards, setCards] = useState([]),
    [busy, setBusy] = useState(false),
    [warning, setWarning] = useState(false),
    [seconds, setSeconds] = useState(15),
    [clock, setClock] = useState(new Date());
  const last = useRef(Date.now()),
    touchSent = useRef(0),
    trailingTouch = useRef(null);
  const load = useCallback(
    () =>
      run(async () => {
        const a = await api(user ? "/kiosk/areas" : "/public/areas");
        setAreas(a);
        setSelected((old) =>
          a.some((x) => x.id === old) ? old : a[0]?.id || null,
        );
      }),
    [!!user],
  );
  useEffect(() => {
    setSelected(null);
    setLogs([]);
    load();
    const t = setInterval(() => {
      load();
      setClock(new Date());
    }, 5000);
    return () => clearInterval(t);
  }, [load]);
  const fetchDetails = useCallback(() => {
    if (!selected) return;
    run(async () => {
      setReadings(
        await api((user ? "/kiosk" : "/public") + "/readings/" + selected),
      );
      if (user) setLogs(await api("/kiosk/logs/" + selected));
    });
  }, [selected, !!user]);
  useEffect(() => {
    fetchDetails();
    const t = setInterval(fetchDetails, 4000);
    return () => clearInterval(t);
  }, [fetchDetails]);
  const activity = useCallback(() => {
    if (!user) return;
    last.current = Date.now();
    setWarning(false);
    const ping = () => {
      touchSent.current = Date.now();
      api("/kiosk/touch", "POST").catch((e) => notify(e.message, true));
    };
    clearTimeout(trailingTouch.current);
    if (Date.now() - touchSent.current > 10000) ping();
    else trailingTouch.current = setTimeout(ping, 300);
  }, [!!user]);
  useEffect(() => {
    if (!user) return;
    last.current = Date.now();
    function event() {
      if (Date.now() - last.current < 120000) activity();
    }
    window.addEventListener("pointerdown", event);
    window.addEventListener("keydown", event);
    const t = setInterval(() => {
      const idle = Date.now() - last.current;
      if (idle >= 135000) {
        logout();
        setWarning(false);
        notify("Phiên đã kết thúc do không hoạt động.");
      } else if (idle >= 120000) {
        setWarning(true);
        setSeconds(Math.ceil((135000 - idle) / 1000));
      }
    }, 1000);
    return () => {
      clearInterval(t);
      clearTimeout(trailingTouch.current);
      window.removeEventListener("pointerdown", event);
      window.removeEventListener("keydown", event);
    };
  }, [!!user, activity]);
  async function connect() {
    const c = await run(() => api("/kiosk/cards"));
    if (c) {
      setCards(c);
      setModal("login");
    }
  }
  async function login(e) {
    e.preventDefault();
    setBusy(true);
    const f = Object.fromEntries(new FormData(e.target));
    await run(async () => {
      signed(
        await api("/kiosk/login", "POST", { ...f, cardId: Number(f.cardId) }),
      );
      setModal(null);
      notify("Xác thực thẻ thành công");
    });
    setBusy(false);
  }
  async function command(d, action, extra = {}) {
    setBusy(true);
    await run(async () => {
      await api("/kiosk/devices/" + d.id + "/command", "POST", {
        action,
        ...extra,
      });
      notify("Đã gửi yêu cầu. Chờ thiết bị ảo xác nhận.");
      fetchDetails();
      setModal(null);
      setTimeout(() => {
        load();
        fetchDetails();
      }, 1600);
    });
    setBusy(false);
  }
  const area = areas.find((a) => a.id === selected);
  return (
    <div className="kiosk">
      <header className="kiosk-header">
        <Brand />
        <div className="kiosk-location">
          <MapPin size={17} />
          <div>
            Trang trại An Nhiên<small>Kiosk cổng chính · Thiết bị ảo</small>
          </div>
        </div>
        <div className="kiosk-clock">
          {clock.toLocaleTimeString("vi-VN", {
            hour: "2-digit",
            minute: "2-digit",
          })}
          <small>{clock.toLocaleDateString("vi-VN")}</small>
        </div>
        {user ? (
          <div className="kiosk-person">
            <span className="avatar pale">{user.name?.slice(0, 1)}</span>
            <div>
              <strong>{user.name}</strong>
              <small>Đã xác thực thẻ</small>
            </div>
            <Button variant="secondary" onClick={() => setModal("pin")}>
              <KeyRound size={16} />
              Đổi PIN
            </Button>
            <Button onClick={logout}>
              <LogOut size={16} />
              Hoàn tất
            </Button>
          </div>
        ) : (
          <Button onClick={connect}>
            <CreditCard size={18} />
            Kết nối thẻ ảo
          </Button>
        )}
      </header>
      <main className="kiosk-main">
        <div className="page-heading">
          <div>
            <span className="eyebrow">
              {user ? "KHÔNG GIAN LÀM VIỆC CỦA BẠN" : "GIÁM SÁT TRANG TRẠI"}
            </span>
            <h1>
              {user ? "Chăm sóc khu vực được cấp" : "Nhịp sống của trang trại"}
            </h1>
            <p className="muted">
              {user
                ? "Chọn area để điều khiển theo quyền và xem lịch sử."
                : "Thông số công khai. Kết nối thẻ và nhập PIN để thực hiện thao tác."}
            </p>
          </div>
          <span className="environment">
            <span className="live-dot" /> Cập nhật mỗi 10 giây
          </span>
        </div>
        <div className="area-tabs">
          {areas.map((a) => (
            <button
              key={a.id}
              onClick={() => setSelected(a.id)}
              className={selected === a.id ? "active" : ""}
            >
              <Sprout size={20} />
              <span>
                {a.name}
                <small>
                  {a.devices.filter((d) => d.online).length} thiết bị online
                </small>
              </span>
              {selected === a.id && <CheckCircle2 size={18} />}
            </button>
          ))}
        </div>
        {!areas.length ? (
          <Empty
            title={user ? "Bạn chưa được cấp area" : "Chưa có area"}
            text={
              user
                ? "Liên hệ admin để được gán bộ quyền."
                : "Admin cần tạo area trước."
            }
          />
        ) : (
          area && (
            <>
              <div className="sensor-grid">
                {area.readings.map((s) => {
                  const I = sensorIcons[s.type];
                  return (
                    <div className={"sensor-card " + s.type} key={s.id}>
                      <div>
                        <span className="sensor-icon">
                          <I size={23} />
                        </span>
                        <span className="live-dot" />
                      </div>
                      <p>{sensorNames[s.type]}</p>
                      <strong>
                        {s.value ?? "—"}
                        <span>{s.unit}</span>
                      </strong>
                      <small>Cập nhật {fmt(s.measured_at)}</small>
                    </div>
                  );
                })}
              </div>
              <div className="kiosk-columns">
                <section className="panel chart-panel">
                  <div className="panel-heading">
                    <div>
                      <h2>Lịch sử cảm biến</h2>
                      <p className="muted">Các mẫu đo gần nhất · {area.name}</p>
                    </div>
                    <select
                      aria-label="Chọn chỉ số biểu đồ"
                      className="metric-select"
                      value={metric}
                      onChange={(e) => setMetric(e.target.value)}
                    >
                      {Object.entries(sensorNames).map(([k, v]) => (
                        <option key={k} value={k}>
                          {v}
                        </option>
                      ))}
                    </select>
                  </div>
                  <Sparkline rows={readings} type={metric} />
                  <div className="chart-axis">
                    <span>
                      {readings.length
                        ? fmt(readings[readings.length - 1].measured_at)
                        : "—"}
                    </span>
                    <span>Hiện tại</span>
                  </div>
                </section>
                <section className="panel control-panel">
                  <div className="panel-heading">
                    <h2>Điều khiển thiết bị</h2>
                    {!user && <Lock size={19} />}
                  </div>
                  {area.devices.map((d) => {
                    const permits =
                      area.permissions?.map((p) => p.action) || [];
                    const can = user && permits.includes(d.type);
                    return (
                      <div className="control-device" key={d.id}>
                        <div className="control-device-title">
                          <span className="device-icon">
                            {d.type === "PUMP" ? <Droplets /> : <Lightbulb />}
                          </span>
                          <div>
                            <strong>{d.name}</strong>
                            <small>
                              {d.online
                                ? d.auto_enabled
                                  ? "Tự động"
                                  : d.state
                                    ? "Đang bật"
                                    : "Đang tắt"
                                : "Mất kết nối"}
                            </small>
                          </div>
                          <span
                            className={"state-dot " + (d.state ? "on" : "")}
                          />
                        </div>
                        {can ? (
                          <div className="control-buttons">
                            <Button
                              variant={d.state ? "secondary" : "primary"}
                              disabled={busy || !d.online}
                              onClick={() => command(d, d.state ? "OFF" : "ON")}
                            >
                              <Power size={16} />
                              {d.state ? "Tắt" : "Bật"}
                            </Button>
                            {d.type === "PUMP" && (
                              <Button
                                variant="secondary"
                                disabled={busy || !d.online}
                                onClick={() =>
                                  setModal({ type: "irrigate", device: d })
                                }
                              >
                                Tưới hẹn giờ
                              </Button>
                            )}
                          </div>
                        ) : (
                          <div className="locked-control">
                            <Lock size={14} />
                            {user
                              ? "Không có quyền điều khiển"
                              : "Xác thực thẻ để thao tác"}
                          </div>
                        )}
                        {user &&
                          permits.includes("AUTO") &&
                          d.type === "PUMP" && (
                            <button
                              className="text-btn"
                              onClick={() =>
                                setModal({ type: "auto", device: d })
                              }
                            >
                              <Settings size={15} />
                              Cấu hình tự động
                            </button>
                          )}
                      </div>
                    );
                  })}
                </section>
              </div>
              {user && (
                <>
                  <div className="section-title">
                    <h2>Lịch sử thao tác · {area.name}</h2>
                    <span>Tất cả nhân viên trong area</span>
                  </div>
                  <Logs rows={logs} />
                </>
              )}
            </>
          )
        )}
        {!user && (
          <div className="kiosk-bottom-banner">
            <CreditCard size={26} />
            <div>
              <strong>Mỗi nhân viên, một kết nối riêng</strong>
              <p>
                Kết nối thẻ ảo của bạn để truy cập đúng area và thao tác được
                cấp.
              </p>
            </div>
            <Button onClick={connect}>
              Bắt đầu phiên <ArrowRight size={17} />
            </Button>
          </div>
        )}
      </main>
      <footer className="kiosk-footer">
        <span>
          <Sprout size={15} /> An Nhiên Farm
        </span>
        <span>JAVA CARD SIMULATOR · FULL VIRTUAL</span>
        <span>Hệ thống trang trại thông minh</span>
      </footer>
      {modal && (
        <Modal
          title={
            modal === "login"
              ? "Kết nối thẻ nhân viên"
              : modal === "pin"
                ? "Đổi PIN thẻ"
                : modal.type === "auto"
                  ? "Chế độ tưới tự động"
                  : "Tưới theo thời gian"
          }
          onClose={() => !busy && setModal(null)}
        >
          {modal === "login" && (
            <form onSubmit={login}>
              <div className="scan-visual">
                <CreditCard size={52} />
                <span className="scan-ring" />
              </div>
              <p className="muted">
                Mô phỏng đưa thẻ vào đầu đọc. PIN được kiểm tra bởi Applet Java
                Card.
              </p>
              <Field label="Chọn thẻ ảo">
                <select name="cardId" required>
                  <option value="">Chọn thẻ nhân viên</option>
                  {cards.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.full_name} · {c.serial}
                    </option>
                  ))}
                </select>
              </Field>
              <PasswordField
                label="PIN thẻ"
                name="pin"
                inputMode="numeric"
                pattern="[0-9]{4,8}"
                required
                maxLength={8}
                autoComplete="off"
              />
              <Button
                type="submit"
                disabled={busy || !cards.length}
                variant="full"
              >
                {busy ? "Đang xác thực qua APDU…" : "Xác thực thẻ"}
                <ArrowRight size={17} />
              </Button>
              {!cards.length && (
                <p className="warning-note">
                  Chưa có thẻ hoạt động. Admin cần cấp thẻ trước.
                </p>
              )}
            </form>
          )}
          {modal === "pin" && (
            <form
              onSubmit={async (e) => {
                e.preventDefault();
                const f = Object.fromEntries(new FormData(e.target));
                if (f.newPin !== f.confirmPin)
                  return notify("PIN xác nhận chưa trùng nhau.", true);
                setBusy(true);
                await run(async () => {
                  await api("/kiosk/pin", "POST", f);
                  notify("Đổi PIN thành công trên thẻ và cập nhật DB.");
                  setModal(null);
                });
                setBusy(false);
              }}
            >
              {[
                ["oldPin", "PIN hiện tại"],
                ["newPin", "PIN mới"],
                ["confirmPin", "Nhập lại PIN mới"],
              ].map(([n, l]) => (
                <PasswordField
                  key={n} label={l}
                  name={n}
                  pattern="[0-9]{4,8}"
                  inputMode="numeric"
                  required
                  maxLength={8}
                  autoComplete="off"
                />
              ))}
              <Button type="submit" disabled={busy} variant="full">
                Đổi PIN
              </Button>
            </form>
          )}
          {modal.type === "irrigate" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                command(modal.device, "IRRIGATE", {
                  duration: Number(new FormData(e.target).get("duration")),
                });
              }}
            >
              <Field label="Thời gian tưới (giây)">
                <input
                  name="duration"
                  type="number"
                  min="1"
                  max="300"
                  required
                  defaultValue="10"
                />
              </Field>
              <Button type="submit" disabled={busy} variant="full">
                Bắt đầu tưới
              </Button>
            </form>
          )}
          {modal.type === "auto" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const f = new FormData(e.target);
                command(modal.device, "AUTO", {
                  enabled: f.has("enabled"),
                  threshold: Number(f.get("threshold")),
                  duration: Number(f.get("duration")),
                });
              }}
            >
              <label className="check-label">
                <input
                  type="checkbox"
                  name="enabled"
                  defaultChecked={modal.device.auto_enabled}
                />
                Bật tưới tự động
              </label>
              <Field label="Tưới khi độ ẩm đất dưới (%)">
                <input
                  name="threshold"
                  type="number"
                  min="0"
                  max="100"
                  step="1"
                  defaultValue={modal.device.threshold}
                  required
                />
              </Field>
              <Field label="Thời gian mỗi lần tưới (giây)">
                <input
                  name="duration"
                  type="number"
                  min="1"
                  max="300"
                  defaultValue={modal.device.duration}
                  required
                />
              </Field>
              <Button type="submit" disabled={busy} variant="full">
                Lưu cấu hình
              </Button>
            </form>
          )}
        </Modal>
      )}
      {warning && user && (
        <Modal title="Bạn vẫn đang sử dụng kiosk?" onClose={activity}>
          <div className="idle-warning">
            <Clock size={42} />
            <strong>{seconds}s</strong>
            <p>Phiên sẽ tự kết thúc để bảo vệ tài khoản của bạn.</p>
            <Button
              variant="full"
              onClick={() => {
                activity();
                api("/kiosk/touch", "POST").catch(() => {});
              }}
            >
              Tiếp tục sử dụng
            </Button>
            <Button variant="secondary full" onClick={logout}>
              Hoàn tất ngay
            </Button>
          </div>
        </Modal>
      )}
    </div>
  );
}
