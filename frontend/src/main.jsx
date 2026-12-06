import React, { useState, useEffect, useCallback, useRef } from "react";
import { createRoot } from "react-dom/client";
import {
  Sprout,
  ShieldCheck,
  Smartphone,
  Monitor,
  ArrowUpRight,
  ArrowRight,
  Lock,
  User,
  Eye,
  EyeOff,
  AlertTriangle,
  CheckCircle2,
  X,
  Leaf,
} from "lucide-react";
import Admin from "./Admin";
import Employee from "./Employee";
import Kiosk from "./Kiosk";
import "./style.css";
import "@fontsource/be-vietnam-pro/400.css";
import "@fontsource/be-vietnam-pro/500.css";
import "@fontsource/be-vietnam-pro/600.css";
import "@fontsource/be-vietnam-pro/700.css";
import {
  api,
  authToken,
  setAuthToken,
  routes,
  Brand,
  Field,
  Button,
} from "./shared";
function App() {
  const [user, setUser] = useState(null),
    [toast, setToast] = useState(null),
    [loading, setLoading] = useState(!!authToken);
  const toastTimer = useRef();
  const notify = useCallback((message, error = false) => {
    setToast({ message, error });
    clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setToast(null), 6500);
  }, []);
  const logout = useCallback(async () => {
    try {
      await api("/auth/logout", "POST");
    } catch {}
    setAuthToken(null);
    localStorage.removeItem("agri-" + routes);
    sessionStorage.removeItem("agri-kiosk");
    setUser(null);
  }, []);
  useEffect(() => {
    const expired = () => {
      logout();
      notify("Phiên đã kết thúc. Vui lòng xác thực lại.", true);
    };
    window.addEventListener("sessionexpired", expired);
    if (authToken)
      api("/me")
        .then((u) =>
          setUser({
            name: u.full_name,
            role: routes === "kiosk" ? "KIOSK" : u.role,
          }),
        )
        .catch(() => logout())
        .finally(() => setLoading(false));
    return () => window.removeEventListener("sessionexpired", expired);
  }, []);
  function signed(data) {
    setAuthToken(data.token);
    // Security branch: bearer token is held in memory only.
    setUser(data);
  }
  const run = async (fn) => {
    try {
      return await fn();
    } catch (e) {
      notify(e.message, true);
      return null;
    }
  };
  return (
    <>
      {loading ? (
        <div className="boot">
          <Brand />
          <span className="spinner" />
          Đang kết nối nông trại…
        </div>
      ) : routes === "landing" ? (
        <Landing />
      ) : routes === "kiosk" ? (
        <Kiosk
          user={user}
          signed={signed}
          logout={logout}
          notify={notify}
          run={run}
        />
      ) : !user ? (
        <Login mode={routes} signed={signed} run={run} />
      ) : routes === "admin" ? (
        <Admin user={user} logout={logout} notify={notify} run={run} />
      ) : (
        <Employee user={user} logout={logout} notify={notify} run={run} />
      )}{" "}
      {toast && (
        <div role="status" className={"toast " + (toast.error ? "error" : "")}>
          <span>
            {toast.error ? (
              <AlertTriangle size={19} />
            ) : (
              <CheckCircle2 size={19} />
            )}
          </span>
          {toast.message}
          <button aria-label="Đóng thông báo" onClick={() => setToast(null)}>
            <X size={16} />
          </button>
        </div>
      )}
    </>
  );
}
function Landing() {
  return (
    <div className="landing">
      <Brand />
      <div className="eyebrow">NÔNG NGHIỆP THÔNG MINH · THẺ JAVA CARD</div>
      <h1>
        Một nông trại.
        <br />
        <em>Mọi kết nối xanh.</em>
      </h1>
      <p>
        Quản lý nhân sự, xác thực thẻ và chăm sóc từng khu vực
        <br />
        trong một hệ sinh thái nông trại ảo.
      </p>
      <div className="portal-grid">
        {[
          [
            "/admin",
            ShieldCheck,
            "Quản trị",
            "Duyệt hồ sơ, cấp thẻ và phân quyền.",
          ],
          [
            "/employee",
            Smartphone,
            "Nhân viên",
            "Gửi yêu cầu và quản lý thẻ cá nhân.",
          ],
          [
            "/kiosk",
            Monitor,
            "Kiosk nông trại",
            "Kết nối thẻ, giám sát và điều khiển.",
          ],
        ].map(([url, Icon, name, desc]) => (
          <a href={url} className="portal" key={url}>
            <Icon />
            <h2>{name}</h2>
            <p>{desc}</p>
            <ArrowUpRight />
          </a>
        ))}
      </div>
      <span className="footnote">
        Môi trường mô phỏng • PostgreSQL + Oracle Java Card Simulator
      </span>
    </div>
  );
}
function Login({ mode, signed, run }) {
  const [busy, setBusy] = useState(false),
    [visible, setVisible] = useState(false);
  async function submit(e) {
    e.preventDefault();
    setBusy(true);
    const b = Object.fromEntries(new FormData(e.target));
    await run(async () => {
      const d = await api("/auth/login", "POST", b);
      if (d.role !== (mode === "admin" ? "ADMIN" : "NV"))
        throw Error("Tài khoản không thuộc giao diện này.");
      signed(d);
    });
    setBusy(false);
  }
  return (
    <div className="login-layout">
      <section className="login-story">
        <Brand light />
        <span className="story-label">
          <Leaf size={16} /> CÔNG NGHỆ CHO MỘT TƯƠNG LAI XANH
        </span>
        <h1>
          Chăm từng khu vườn.
          <br />
          Kết nối từng
          <br />
          <em>con người.</em>
        </h1>
        <p>Hệ thống thẻ nhân viên và quản lý nông trại thông minh An Nhiên.</p>
        <div className="field-art">
          <div className="field-row" />
          <div className="field-row" />
          <div className="field-row" />
          <span className="sun-orb" />
          <Sprout size={120} />
        </div>
        <footer>
          AN NHIÊN FARM <span>01 / NÔNG TRẠI KẾT NỐI</span>
        </footer>
      </section>
      <section className="login-form">
        <a className="back-link" href="/">
          ← Chọn giao diện
        </a>
        <div className="login-inner">
          <span className="circle-icon">
            {mode === "admin" ? <ShieldCheck /> : <User />}
          </span>
          <span className="eyebrow">
            {mode === "admin" ? "CỔNG QUẢN TRỊ" : "DÀNH CHO NHÂN VIÊN"}
          </span>
          <h2>Chào mừng trở lại</h2>
          <p className="muted">
            Đăng nhập để{" "}
            {mode === "admin"
              ? "quản lý nông trại của bạn."
              : "theo dõi hồ sơ và thẻ của bạn."}
          </p>
          <form onSubmit={submit}>
            <Field label="Tên tài khoản">
              <input
                name="username"
                autoComplete="username"
                required
                placeholder={mode === "admin" ? "admin" : "Tài khoản được cấp"}
              />
            </Field>
            <Field label="Mật khẩu">
              <div className="password">
                <input
                  name="password"
                  type={visible ? "text" : "password"}
                  autoComplete="current-password"
                  required
                  placeholder="Nhập mật khẩu"
                />
                <button
                  type="button"
                  aria-label="Hiện mật khẩu"
                  onClick={() => setVisible(!visible)}
                >
                  {visible ? <EyeOff size={18} /> : <Eye size={18} />}
                </button>
              </div>
            </Field>
            <Button type="submit" disabled={busy} variant="full">
              {busy ? "Đang đăng nhập…" : "Đăng nhập"}
              <ArrowRight size={18} />
            </Button>
          </form>
          <div className="info-note">
            <Lock size={17} />
            {mode === "admin"
              ? "Chỉ dành cho tài khoản quản trị viên."
              : "Tài khoản do admin cấp. PIN thẻ khác mật khẩu đăng nhập."}
          </div>
        </div>
        <small className="login-footer">AgriCard • Nông trại An Nhiên</small>
      </section>
    </div>
  );
}
createRoot(document.getElementById("root")).render(<App />);
