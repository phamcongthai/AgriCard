import React, { useEffect, useId, useRef, useState } from "react";
import { Eye, EyeOff, Leaf, Sprout, X } from "lucide-react";
export const labels = {
  PENDING: "Chờ duyệt",
  REVISION: "Cần bổ sung",
  REJECTED: "Từ chối",
  ISSUED: "Đã cấp",
  PROVISIONING: "Đang ghi thẻ",
  FAILED: "Thất bại",
  ACTIVE: "Hoạt động",
  LOCKED: "Đã khóa",
  PIN_BLOCKED: "PIN đã khóa",
  REVOKED: "Đã thu hồi",
  SENT: "Đang gửi",
  SUCCESS: "Thành công",
  SUPERSEDED: "Đã thay thế",
};
export const actions = {
  VIEW: "Xem khu vực",
  PUMP: "Điều khiển bơm",
  LIGHT: "Điều khiển đèn",
  AUTO: "Cấu hình tự động",
};
export const actionLabels = {
  ON: "Bật thiết bị",
  OFF: "Tắt thiết bị",
  AUTO: "Cấu hình tự động",
  IRRIGATE: "Tưới hẹn giờ",
  IRRIGATION_END: "Hoàn tất tưới",
  AUTO_START: "Tự động bắt đầu tưới",
  AUTO_END: "Tự động kết thúc tưới",
  DENIED: "Từ chối quyền",
  CARD_ISSUE: "Cấp thẻ",
  CARD_LOGIN: "Xác thực thẻ",
  CARD_AUTH_FAILED: "Xác thực thất bại",
  CARD_RSA_VERIFY: "Kiểm tra chữ ký RSA",
  CARD_REVOKED: "Thu hồi thẻ",
  CARD_LOCKED: "Khóa thẻ",
  CARD_ACTIVE: "Mở khóa thẻ",
  PIN_CHANGE: "Đổi PIN",
  PIN_CHANGE_PENDING: "Chờ xác nhận đổi PIN",
  PIN_CHANGE_FAILED: "Đổi PIN thất bại",
  PIN_SYNC: "Đồng bộ PIN sau xác thực thẻ",
  USER_UPDATE: "Cập nhật nhân viên",
  USER_DELETE: "Xóa nhân viên",
  GROUP_UPDATE: "Cập nhật bộ quyền",
  SESSION_END: "Kết thúc phiên",
};
export const fmt = (d) =>
  d
    ? new Date(d).toLocaleString("vi-VN", {
        hour: "2-digit",
        minute: "2-digit",
        day: "2-digit",
        month: "2-digit",
      })
    : "—";
export const routes = location.pathname.startsWith("/admin")
  ? "admin"
  : location.pathname.startsWith("/employee")
    ? "employee"
    : location.pathname.startsWith("/kiosk")
      ? "kiosk"
      : "landing";
// Tokens stay in memory. Reloading/closing a tab requires a new login.
localStorage.removeItem("agri-" + routes);
sessionStorage.removeItem("agri-" + routes);
export let authToken = null;
export async function api(path, method = "GET", body) {
  if (method === "POST" && path.endsWith("/command") && body) {
    body = { ...body, requestId: crypto.randomUUID() };
  }
  const res = await fetch("/api" + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(authToken ? { Authorization: "Bearer " + authToken } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  let data;
  try {
    data = await res.json();
  } catch {
    throw Error("Máy chủ chưa sẵn sàng. Vui lòng thử lại.");
  }
  if (!res.ok) {
    if (
      res.status === 401 &&
      authToken &&
      !path.includes("login") &&
      !path.endsWith("/pin")
    )
      window.dispatchEvent(new Event("sessionexpired"));
    throw Error(data.error || "Không thể thực hiện thao tác");
  }
  return data;
}
export function Badge({ status, children }) {
  return (
    <span className={"badge " + (status || "")}>
      {children || labels[status] || status}
    </span>
  );
}
export function Button({
  children,
  onClick,
  variant = "",
  disabled,
  type = "button",
  ...rest
}) {
  return (
    <button
      type={type}
      className={"btn " + variant}
      onClick={onClick}
      disabled={disabled}
      {...rest}
    >
      {children}
    </button>
  );
}
export function Field({ label, children, hint }) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
      {hint && <small>{hint}</small>}
    </label>
  );
}
export function PasswordField({ label, hint, ...props }) {
  const id = useId();
  const input = useRef(null);
  const [visible, setVisible] = useState(false);
  const secret = props.inputMode === "numeric" ? "PIN" : "mật khẩu";
  useEffect(() => {
    const form = input.current.form;
    const hide = () => setVisible(false);
    form?.addEventListener("reset", hide);
    return () => form?.removeEventListener("reset", hide);
  }, []);
  return (
    <div className="field">
      <label id={id + "-label"} htmlFor={id}>{label}</label>
      <div className="password">
        <input
          {...props}
          id={id}
          ref={input}
          type={visible ? "text" : "password"}
          aria-describedby={hint ? id + "-hint" : undefined}
        />
        <button
          type="button"
          aria-label={(visible ? "Ẩn " : "Hiện ") + secret}
          aria-describedby={id + "-label"}
          aria-controls={id}
          onMouseDown={(event) => event.preventDefault()}
          onClick={() => setVisible((shown) => !shown)}
        >
          {visible ? <EyeOff size={18} /> : <Eye size={18} />}
        </button>
      </div>
      {hint && <small id={id + "-hint"}>{hint}</small>}
    </div>
  );
}
export function Empty({
  title = "Chưa có dữ liệu",
  text = "Dữ liệu sẽ xuất hiện tại đây khi có hoạt động.",
  icon: Icon = Leaf,
}) {
  return (
    <div className="empty">
      <Icon size={34} />
      <h3>{title}</h3>
      <p>{text}</p>
    </div>
  );
}
export function Modal({ title, children, onClose, wide = false }) {
  return (
    <div
      className="modal-scrim"
      onMouseDown={(e) => e.target === e.currentTarget && onClose()}
    >
      <section
        className={"modal " + (wide ? "wide" : "")}
        role="dialog"
        aria-modal="true"
        aria-label={title}
      >
        <header>
          <h2>{title}</h2>
          <button className="icon-btn" aria-label="Đóng" onClick={onClose}>
            <X />
          </button>
        </header>
        {children}
      </section>
    </div>
  );
}
export function Brand({ light = false }) {
  return (
    <div className={"brand " + (light ? "light" : "")}>
      <span className="brand-icon">
        <Sprout size={24} />
      </span>
      <div>
        Agri<span>Card</span>
        <small>Hệ thống trang trại thông minh</small>
      </div>
    </div>
  );
}
export function Stat({ label, value, icon: Icon, note }) {
  return (
    <div className="stat">
      <div>
        <span>{label}</span>
        <strong>{value ?? "—"}</strong>
        <small>{note}</small>
      </div>
      <span className="stat-icon">
        <Icon size={23} />
      </span>
    </div>
  );
}
export function Logs({ rows }) {
  return (
    <section className="panel table-wrap">
      {rows.length ? (
        <table>
          <thead>
            <tr>
              <th>Thời gian</th>
              <th>Người thực hiện</th>
              <th>Area / Thiết bị</th>
              <th>Thao tác</th>
              <th>Kết quả</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((l) => (
              <tr key={l.id}>
                <td>{fmt(l.created_at)}</td>
                <td>{l.full_name || "Hệ thống tự động"}</td>
                <td>
                  {l.area_name || "—"}
                  <small>{l.device_name}</small>
                </td>
                <td>
                  <strong>{actionLabels[l.action] || l.action}</strong>
                  <small>{l.detail}</small>
                </td>
                <td>
                  <Badge status={l.status} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : (
        <Empty
          title="Chưa có lịch sử"
          text="Các thao tác tại khu vực sẽ được ghi nhận tại đây."
        />
      )}
    </section>
  );
}

export function setAuthToken(token) {
  authToken = token;
}
