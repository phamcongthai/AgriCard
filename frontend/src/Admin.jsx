import React, { useState, useEffect, useCallback, useRef } from "react";
import {
  Sprout,
  LayoutDashboard,
  Users,
  ClipboardList,
  ShieldCheck,
  CreditCard,
  MapPin,
  History,
  LogOut,
  ArrowUpRight,
  ArrowRight,
  Plus,
  Search,
  Check,
  ChevronRight,
  RefreshCw,
  Lock,
  CheckCircle2,
  Wifi,
  WifiOff,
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
  Stat,
  Logs,
  actions,
  actionLabels,
  labels,
  fmt,
} from "./shared";
const menu = [
  ["overview", "Tổng quan", LayoutDashboard],
  ["users", "Nhân viên", Users],
  ["requests", "Yêu cầu cấp thẻ", ClipboardList],
  ["groups", "Bộ quyền", ShieldCheck],
  ["cards", "Thẻ đã cấp", CreditCard],
  ["areas", "Areas & thiết bị", MapPin],
  ["logs", "Lịch sử", History],
];

function ProfileFields({ profile, record }) {
  let offset = 0;
  const labels = [
    "Mã thẻ",
    "Mã nhân viên",
    "Họ tên không dấu",
    "Ngày sinh",
    "CCCD",
  ];
  return (
    <div className="crypto-fields">
      {profile.split("|").map((value, i) => {
        const start = offset;
        offset += value.length + 1;
        // GCM preserves message length. A field may cross a 200-byte record boundary.
        const fits = start + value.length <= 200;
        return (
          <div className="crypto-field" key={i}>
            <strong>{labels[i] || "Trường " + (i + 1)}</strong>
            <span>{value}</span>
            <small>
              Byte {start}–{start + value.length - 1} trong hồ sơ ASCII
            </small>
            <code>
              {fits
                ? record.slice(24 + start * 2, 24 + (start + value.length) * 2)
                : "Nằm ở các bản ghi tiếp theo"}
            </code>
            <small>
              Đoạn ciphertext tương ứng; dùng chung nonce/tag của bản ghi.
            </small>
          </div>
        );
      })}
    </div>
  );
}
export default function Admin({ user, logout, notify, run }) {
  const [page, setPage] = useState("overview"),
    [data, setData] = useState(null),
    [areas, setAreas] = useState([]),
    [groups, setGroups] = useState([]),
    [modal, setModal] = useState(null),
    [busy, setBusy] = useState(false),
    [query, setQuery] = useState(""),
    [status, setStatus] = useState("ALL");
  const currentPage = useRef(page);
  currentPage.current = page;
  function navigate(next) {
    setData(null);
    setPage(next);
  }
  const load = useCallback(
    () =>
      run(async () => {
        const [d, a, g] = await Promise.all([
          api("/admin/" + page),
          api("/admin/areas"),
          api("/admin/groups"),
        ]);
        if (currentPage.current !== page) return;
        setData(d);
        setAreas(a);
        setGroups(g);
      }),
    [page],
  );
  useEffect(() => {
    setData(null);
    setQuery("");
    setStatus("ALL");
    load();
  }, [page]);
  async function mutate(path, body, message, method = "POST") {
    setBusy(true);
    const result = await run(async () => {
      const r = await api(path, method, body);
      notify(message);
      setModal(null);
      await load();
      return r;
    });
    setBusy(false);
    return result;
  }
  const list = Array.isArray(data)
    ? data.filter(
        (x) =>
          JSON.stringify(x).toLowerCase().includes(query.toLowerCase()) &&
          (status === "ALL" || x.status === status),
      )
    : [];
  const title = menu.find((x) => x[0] === page)[1];
  return (
    <div className="admin-shell">
      <aside className="sidebar">
        <Brand light />
        <div className="workspace">
          <span className="live-dot" />
          Trang trại An Nhiên<small>Môi trường mô phỏng</small>
        </div>
        <span className="nav-label">KHÔNG GIAN QUẢN TRỊ</span>
        <nav>
          {menu.map(([key, name, Icon]) => (
            <button
              key={key}
              className={page === key ? "active" : ""}
              onClick={() => navigate(key)}
            >
              <Icon size={19} />
              {name}
              {page === key && <span className="nav-dot" />}
            </button>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <div className="mini-illustration">
            <Sprout size={30} />
            <span>
              Nuôi dưỡng hôm nay.
              <br />
              Bền vững ngày mai.
            </span>
          </div>
          <button onClick={logout}>
            <LogOut size={18} />
            Đăng xuất
          </button>
        </div>
      </aside>
      <main className="admin-main">
        <header className="topbar">
          <span>
            Trang trại <ChevronRight size={14} /> <strong>{title}</strong>
          </span>
          <div>
            <span className="environment">
              <span className="live-dot" />
              Hệ thống ảo
            </span>
            <span className="avatar">AD</span>
            <div className="user-name">
              {user.name}
              <small>Quản trị viên</small>
            </div>
          </div>
        </header>
        <div className="content">
          <div className="page-heading">
            <div>
              <span className="eyebrow">AN NHIÊN WORKSPACE</span>
              <h1>{title}</h1>
              <p className="muted">
                {
                  {
                    overview:
                      "Một góc nhìn tổng thể cho trang trại đang phát triển.",
                    users: "Quản lý con người, kết nối những giá trị.",
                    requests: "Kiểm tra hồ sơ và phát hành thẻ nhân viên.",
                    groups: "Đúng người, đúng khu vực, đúng quyền hạn.",
                    cards: "Theo dõi vòng đời thẻ Java Card của nhân viên.",
                    areas: "Giám sát từng khu vực và thiết bị mô phỏng.",
                    logs: "Mọi thao tác đều có dấu vết rõ ràng.",
                  }[page]
                }
              </p>
            </div>
            <div className="heading-actions">
              <Button variant="secondary" onClick={load}>
                <RefreshCw size={16} />
                Làm mới
              </Button>
              {["users", "groups", "areas"].includes(page) && (
                <Button onClick={() => setModal({ type: page })}>
                  <Plus size={17} />
                  {page === "users"
                    ? "Tạo nhân viên"
                    : page === "groups"
                      ? "Tạo bộ quyền"
                      : "Thêm area"}
                </Button>
              )}
            </div>
          </div>
          {!data ? (
            <div className="loading-panel">
              <span className="spinner" />
              Đang tải dữ liệu…
            </div>
          ) : (
            <>
              {page === "overview" ? (
                <>
                  <section className="welcome-banner">
                    <div>
                      <span className="eyebrow">
                        CHÀO NGÀY MỚI, QUẢN TRỊ VIÊN
                      </span>
                      <h2>
                        Trang trại xanh.
                        <br />
                        Vận hành thông minh.
                      </h2>
                      <p>
                        Có <b>{data.pending} yêu cầu</b> cấp thẻ đang cần bạn xử
                        lý.
                      </p>
                      <Button onClick={() => navigate("requests")}>
                        Xem yêu cầu <ArrowRight size={16} />
                      </Button>
                    </div>
                    <div className="banner-art">
                      <div className="plant-circle">
                        <Sprout size={100} />
                      </div>
                      <span className="floating-tag">
                        <CheckCircle2 size={17} /> Kết nối an toàn
                      </span>
                    </div>
                  </section>
                  <div className="stats-grid">
                    <Stat
                      label="Nhân viên"
                      value={data.users}
                      icon={Users}
                      note="Cùng chăm sóc trang trại"
                    />
                    <Stat
                      label="Chờ xử lý"
                      value={data.pending}
                      icon={ClipboardList}
                      note="Hồ sơ cần được duyệt"
                    />
                    <Stat
                      label="Thẻ hoạt động"
                      value={data.cards}
                      icon={CreditCard}
                      note="Java Card Simulator"
                    />
                    <Stat
                      label="Thiết bị online"
                      value={data.online}
                      icon={Wifi}
                      note={`Trong ${data.areas} khu vực`}
                    />
                  </div>
                  <div className="two-col">
                    <section className="panel">
                      <div className="panel-heading">
                        <h2>Khu vực trang trại</h2>
                        <button
                          className="text-btn"
                          onClick={() => navigate("areas")}
                        >
                          Xem tất cả <ArrowUpRight size={15} />
                        </button>
                      </div>
                      {areas.map((a, i) => (
                        <div className="area-row" key={a.id}>
                          <span className={"area-symbol tone" + i}>
                            <Sprout />
                          </span>
                          <div>
                            <strong>{a.name}</strong>
                            <small>{a.description}</small>
                          </div>
                          <Badge status="ACTIVE">
                            {a.devices.filter((d) => d.online).length} online
                          </Badge>
                        </div>
                      ))}
                    </section>
                    <section className="panel">
                      <div className="panel-heading">
                        <h2>Hoạt động gần đây</h2>
                        <History size={19} />
                      </div>
                      {data.logs.length ? (
                        data.logs.slice(0, 5).map((l) => (
                          <div className="timeline-row" key={l.id}>
                            <span className="timeline-dot" />
                            <div>
                              <strong>{l.full_name || "Hệ thống"}</strong>
                              <p>
                                {l.action} · {l.area_name || l.detail}
                              </p>
                              <small>{fmt(l.created_at)}</small>
                            </div>
                            <Badge status={l.status} />
                          </div>
                        ))
                      ) : (
                        <Empty
                          title="Ngày mới bắt đầu"
                          text="Hoạt động của trang trại sẽ được ghi nhận ở đây."
                        />
                      )}
                    </section>
                  </div>
                </>
              ) : (
                <>
                  <div className="toolbar">
                    <div className="search">
                      <Search size={17} />
                      <input
                        aria-label="Tìm kiếm"
                        placeholder="Tìm kiếm…"
                        value={query}
                        onChange={(e) => setQuery(e.target.value)}
                      />
                    </div>
                    {["requests", "cards"].includes(page) && (
                      <select
                        aria-label="Lọc trạng thái"
                        value={status}
                        onChange={(e) => setStatus(e.target.value)}
                      >
                        <option value="ALL">Tất cả trạng thái</option>
                        {(page === "requests"
                          ? [
                              "PENDING",
                              "REVISION",
                              "REJECTED",
                              "ISSUED",
                              "FAILED",
                            ]
                          : [
                              "ACTIVE",
                              "LOCKED",
                              "PIN_BLOCKED",
                              "REVOKED",
                              "FAILED",
                            ]
                        ).map((x) => (
                          <option key={x} value={x}>
                            {labels[x]}
                          </option>
                        ))}
                      </select>
                    )}
                    <span className="muted">{list.length} kết quả</span>
                  </div>
                  {page === "users" && (
                    <section className="panel table-wrap">
                      <table>
                        <thead>
                          <tr>
                            <th>Nhân viên</th>
                            <th>Tài khoản</th>
                            <th>Bộ quyền</th>
                            <th>Trạng thái</th>
                            <th />
                          </tr>
                        </thead>
                        <tbody>
                          {list.map((u) => (
                            <tr key={u.id}>
                              <td>
                                <div className="person">
                                  <span className="avatar pale">
                                    {u.full_name.slice(0, 1)}
                                  </span>
                                  <div>
                                    <strong>{u.full_name}</strong>
                                    <small>
                                      {u.role === "ADMIN"
                                        ? "Quản trị viên"
                                        : "NV" + String(u.id).padStart(3, "0")}
                                    </small>
                                  </div>
                                </div>
                              </td>
                              <td>{u.username}</td>
                              <td>{u.group_name || "Chưa cấp"}</td>
                              <td>
                                <Badge
                                  status={u.active ? "ACTIVE" : "LOCKED"}
                                />
                              </td>
                              <td>
                                {u.role !== "ADMIN" && (
                                  <div className="employee-actions">
                                    <Button
                                      variant="small secondary"
                                      onClick={() =>
                                        setModal({ type: "editUser", user: u })
                                      }
                                    >
                                      Quản lý
                                    </Button>
                                    <Button
                                      variant="small danger"
                                      aria-label={`Xóa nhân viên ${u.full_name} (@${u.username})`}
                                      onClick={() =>
                                        setModal({
                                          type: "deleteUser",
                                          user: u,
                                        })
                                      }
                                    >
                                      Xóa
                                    </Button>
                                  </div>
                                )}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </section>
                  )}
                  {page === "requests" && (
                    <section className="panel table-wrap">
                      {list.length ? (
                        <table>
                          <thead>
                            <tr>
                              <th>Nhân viên</th>
                              <th>CCCD</th>
                              <th>Ngày gửi</th>
                              <th>Trạng thái</th>
                              <th />
                            </tr>
                          </thead>
                          <tbody>
                            {list.map((q) => (
                              <tr key={q.id}>
                                <td>
                                  <div className="person">
                                    <img className="avatar" src={q.photo} />
                                    <div>
                                      <strong>{q.full_name}</strong>
                                      <small>@{q.username}</small>
                                    </div>
                                  </div>
                                </td>
                                <td>••••••••{q.cccd.slice(-4)}</td>
                                <td>{fmt(q.created_at)}</td>
                                <td>
                                  <Badge status={q.status} />
                                </td>
                                <td>
                                  <Button
                                    variant="small secondary"
                                    onClick={() =>
                                      setModal({ type: "review", request: q })
                                    }
                                  >
                                    Xem hồ sơ <ChevronRight size={14} />
                                  </Button>
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      ) : (
                        <Empty
                          title="Chưa có yêu cầu"
                          text="Hồ sơ nhân viên gửi từ app sẽ xuất hiện tại đây."
                        />
                      )}
                    </section>
                  )}
                  {page === "groups" && (
                    <div className="group-grid">
                      {list.map((g) => (
                        <section className="panel group-card" key={g.id}>
                          <span className="circle-icon">
                            <ShieldCheck />
                          </span>
                          <h2>{g.name}</h2>
                          <p className="muted">
                            {g.description ||
                              "Bộ quyền theo ma trận khu vực và thao tác."}
                          </p>
                          <div className="group-metrics">
                            <span>
                              <Users size={16} />
                              {g.members} nhân viên
                            </span>
                            <span>
                              <MapPin size={16} />
                              {
                                new Set(g.entries.map((e) => e.area_id)).size
                              }{" "}
                              area
                            </span>
                          </div>
                          <Button
                            variant="secondary full"
                            onClick={() =>
                              setModal({ type: "groups", group: g })
                            }
                          >
                            Xem & sửa ma trận <ArrowUpRight size={16} />
                          </Button>
                        </section>
                      ))}
                      {!list.length && <Empty title="Chưa có bộ quyền" />}
                    </div>
                  )}
                  {page === "cards" && (
                    <div className="group-grid">
                      {list.map((c) => (
                        <section className="panel issued-card" key={c.id}>
                          <div className="card-green">
                            <div className="card-brand">
                              <Sprout size={20} /> AGRICARD{" "}
                              <Badge status={c.status} />
                            </div>
                            <div className="card-identity">
                              <img src={c.photo} />
                              <div>
                                <small>THẺ NHÂN VIÊN</small>
                                <h3>{c.full_name}</h3>
                                <span>{c.serial}</span>
                              </div>
                            </div>
                            <small>AN NHIÊN FARM · JAVA CARD</small>
                          </div>
                          <div className="issued-footer">
                            <span>Cấp ngày {fmt(c.issued_at)}</span>
                            <div>
                              {c.status === "ACTIVE" && (
                                <>
                                  <Button
                                    variant="small secondary"
                                    onClick={() =>
                                      mutate(
                                        "/admin/cards/" + c.id + "/status",
                                        { status: "LOCKED" },
                                        "Đã khóa thẻ",
                                      )
                                    }
                                  >
                                    Khóa
                                  </Button>
                                  <Button
                                    variant="small secondary"
                                    onClick={async () => {
                                      const d = await run(() =>
                                        api(
                                          "/admin/cards/" + c.id + "/read",
                                          "POST",
                                        ),
                                      );
                                      if (d)
                                        setModal({ type: "readCard", card: d });
                                    }}
                                  >
                                    Đọc thẻ
                                  </Button>
                                  <Button
                                    variant="small secondary"
                                    disabled={c.crypto_version !== 2}
                                    onClick={async () => {
                                      const d = await run(() =>
                                        api(
                                          "/admin/cards/" + c.id + "/crypto",
                                          "POST",
                                        ),
                                      );
                                      if (d)
                                        setModal({ type: "crypto", card: d });
                                    }}
                                  >
                                    Kiểm tra AES / RSA
                                  </Button>
                                </>
                              )}
                              {c.status === "LOCKED" && (
                                <Button
                                  variant="small secondary"
                                  onClick={() =>
                                    mutate(
                                      "/admin/cards/" + c.id + "/status",
                                      { status: "ACTIVE" },
                                      "Đã mở thẻ",
                                    )
                                  }
                                >
                                  Mở khóa
                                </Button>
                              )}
                              {["ACTIVE", "LOCKED", "PIN_BLOCKED"].includes(
                                c.status,
                              ) && (
                                <Button
                                  variant="small danger"
                                  onClick={() =>
                                    setModal({ type: "revoke", card: c })
                                  }
                                >
                                  Thu hồi
                                </Button>
                              )}
                            </div>
                          </div>
                        </section>
                      ))}
                      {!list.length && (
                        <Empty
                          title="Chưa có thẻ"
                          text="Duyệt yêu cầu để phát hành thẻ đầu tiên."
                        />
                      )}
                    </div>
                  )}
                  {page === "areas" && (
                    <div className="area-grid">
                      {list.map((a, i) => (
                        <section className="panel area-card" key={a.id}>
                          <div className={"area-card-cover tone" + i}>
                            <Sprout size={43} />
                            <span className="chip">
                              AREA {String(a.id).padStart(2, "0")}
                            </span>
                          </div>
                          <h2>{a.name}</h2>
                          <p className="muted">{a.description}</p>
                          <div className="sensor-mini">
                            {a.readings.map((s) => (
                              <button
                                key={s.id}
                                title="Nhập số đo mô phỏng"
                                onClick={() =>
                                  setModal({ type: "sample", sensor: s })
                                }
                              >
                                <small>
                                  {
                                    {
                                      TEMP: "Nhiệt độ",
                                      HUMIDITY: "Độ ẩm",
                                      SOIL: "Ẩm đất",
                                      LIGHT: "Ánh sáng",
                                    }[s.type]
                                  }
                                </small>
                                <strong>
                                  {s.value ?? "—"}
                                  <small>{s.unit}</small>
                                </strong>
                              </button>
                            ))}
                          </div>
                          {a.devices.map((d) => (
                            <div className="device-row" key={d.id}>
                              <span>
                                {d.type === "PUMP" ? (
                                  <span>◉</span>
                                ) : (
                                  <span>☀</span>
                                )}{" "}
                                {d.name}
                              </span>
                              <Badge status={d.online ? "ACTIVE" : "LOCKED"}>
                                {d.online ? "Online" : "Offline"}
                              </Badge>
                              <button
                                className="icon-btn"
                                title="Đổi trạng thái online mô phỏng"
                                onClick={() =>
                                  mutate(
                                    "/admin/devices/" + d.id + "/simulation",
                                    { online: !d.online },
                                    "Đã cập nhật mô phỏng",
                                  )
                                }
                              >
                                {d.online ? (
                                  <WifiOff size={16} />
                                ) : (
                                  <Wifi size={16} />
                                )}
                              </button>
                            </div>
                          ))}
                        </section>
                      ))}
                    </div>
                  )}
                  {page === "logs" && <Logs rows={list} />}
                </>
              )}
            </>
          )}
        </div>
        <footer className="page-footer">
          AgriCard Workspace{" "}
          <span>Thiết bị và thẻ trong môi trường mô phỏng</span>
        </footer>
      </main>
      {modal && (
        <Modal
          title={
            {
              users: "Tạo tài khoản nhân viên",
              editUser: "Quản lý nhân viên",
              deleteUser: "Xóa nhân viên",
              groups: "Ma trận phân quyền",
              areas: "Thêm khu vực",
              review: "Chi tiết yêu cầu cấp thẻ",
              revoke: "Thu hồi thẻ",
              readCard: "Dữ liệu đọc từ thẻ ảo",
              crypto: "Kiểm chứng AES và RSA trên applet",
              sample: "Nhập số đo mô phỏng",
            }[modal.type]
          }
          onClose={() => !busy && setModal(null)}
          wide={["groups", "review", "crypto"].includes(modal.type)}
        >
          {modal.type === "users" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const form = e.currentTarget;
                const { fullName, username, password, confirmPassword } =
                  Object.fromEntries(new FormData(form));
                if (confirmPassword !== password) {
                  form.elements.confirmPassword.focus();
                  return notify("Mật khẩu xác nhận chưa khớp.", true);
                }
                mutate(
                  "/admin/users",
                  { fullName, username, password },
                  "Đã tạo tài khoản nhân viên",
                );
              }}
            >
              <Field label="Họ và tên">
                <input name="fullName" required maxLength={80} />
              </Field>
              <Field label="Tên tài khoản">
                <input
                  name="username"
                  required
                  pattern="[a-zA-Z0-9_.-]{3,40}"
                />
              </Field>
              <PasswordField
                label="Mật khẩu ban đầu"
                hint="Tối thiểu 8 ký tự. Bàn giao riêng cho nhân viên."
                name="password"
                autoComplete="new-password"
                required
                minLength={8}
              />
              <PasswordField
                label="Xác nhận mật khẩu"
                name="confirmPassword"
                autoComplete="new-password"
                required
              />
              <Button type="submit" disabled={busy} variant="full">
                Tạo tài khoản
              </Button>
            </form>
          )}
          {modal.type === "deleteUser" && (
            <>
              <p>
                Xóa <strong>{modal.user.full_name}</strong> (@
                {modal.user.username}) khỏi danh sách nhân viên?
              </p>
              <p>
                Nhân viên sẽ mất quyền truy cập. Thẻ đã cấp sẽ bị thu hồi và các
                yêu cầu cấp thẻ còn mở sẽ được đóng. Lịch sử thao tác vẫn được
                lưu.
              </p>
              <div className="modal-actions">
                <Button
                  variant="secondary"
                  autoFocus
                  disabled={busy}
                  onClick={() => setModal(null)}
                >
                  Hủy
                </Button>
                <Button
                  variant="danger"
                  disabled={busy}
                  onClick={() =>
                    mutate(
                      "/admin/users/" + modal.user.id,
                      undefined,
                      "Đã xóa nhân viên",
                      "DELETE",
                    )
                  }
                >
                  Xóa nhân viên
                </Button>
              </div>
            </>
          )}
          {modal.type === "editUser" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const f = new FormData(e.target);
                mutate(
                  "/admin/users/" + modal.user.id,
                  {
                    groupId: f.get("groupId") ? Number(f.get("groupId")) : null,
                    active: f.has("active"),
                  },
                  "Đã cập nhật nhân viên",
                  "PUT",
                );
              }}
            >
              <p>
                <strong>{modal.user.full_name}</strong> · @{modal.user.username}
              </p>
              <Field label="Bộ quyền">
                <select name="groupId" defaultValue={modal.user.group_id || ""}>
                  <option value="">Chưa cấp quyền</option>
                  {groups.map((g) => (
                    <option key={g.id} value={g.id}>
                      {g.name}
                    </option>
                  ))}
                </select>
              </Field>
              <label className="check-label">
                <input
                  type="checkbox"
                  name="active"
                  defaultChecked={modal.user.active}
                />
                Tài khoản đang hoạt động
              </label>
              <Button type="submit" disabled={busy} variant="full">
                Lưu thay đổi
              </Button>
            </form>
          )}
          {modal.type === "groups" && (
            <GroupEditor
              group={modal.group}
              areas={areas}
              busy={busy}
              save={(b) =>
                mutate(
                  "/admin/groups",
                  b,
                  "Đã lưu bộ quyền. Áp dụng ngay cho nhân viên được gán.",
                )
              }
            />
          )}
          {modal.type === "areas" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                mutate(
                  "/admin/areas",
                  Object.fromEntries(new FormData(e.target)),
                  "Đã tạo area và thiết bị/cảm biến ảo",
                );
              }}
            >
              <Field label="Tên area">
                <input name="name" required />
              </Field>
              <Field label="Mô tả">
                <textarea name="description" />
              </Field>
              <div className="info-note">
                <Sprout size={18} />
                Tự tạo bơm, đèn và 4 cảm biến mô phỏng.
              </div>
              <Button type="submit" disabled={busy} variant="full">
                Thêm area
              </Button>
            </form>
          )}
          {modal.type === "review" && (
            <Review
              request={modal.request}
              groups={groups}
              busy={busy}
              mutate={mutate}
            />
          )}
          {modal.type === "revoke" && (
            <>
              <p>
                Thu hồi thẻ <strong>{modal.card.serial}</strong> của{" "}
                {modal.card.full_name}? Nhân viên sẽ phải gửi yêu cầu cấp lại và
                phiên kiosk hiện tại bị hủy.
              </p>
              <Button
                variant="danger full"
                disabled={busy}
                onClick={() =>
                  mutate(
                    "/admin/cards/" + modal.card.id + "/status",
                    { status: "REVOKED" },
                    "Đã thu hồi thẻ",
                  )
                }
              >
                Xác nhận thu hồi
              </Button>
            </>
          )}
          {modal.type === "readCard" && (
            <>
              <img className="read-photo" src={modal.card.photo} />
              <p className="info-note">
                <CheckCircle2 size={18} />
                {modal.card.source}
              </p>
              <pre className="profile-text">{modal.card.profile}</pre>
              <p className="muted">
                Ảnh và hồ sơ vừa được đọc trực tiếp qua APDU, không lấy từ bản
                ảnh trong DB.
              </p>
            </>
          )}
          {modal.type === "crypto" && (
            <div className="crypto-evidence">
              <p className="info-note">
                <CheckCircle2 size={18} /> RSA hợp lệ · Thử thách mới cho mỗi
                lần kiểm tra
              </p>
              <p>
                <strong>{modal.card.serial}</strong> · {modal.card.algorithm}
              </p>
              <p className="muted">
                Nguồn: {modal.card.source}. Các bản ghi dưới đây được đọc trực
                tiếp từ vùng lưu mã hóa của applet, không phải mã hóa lại ở
                trình duyệt.
              </p>
              <div className="crypto-profile">
                <img
                  className="read-photo"
                  src={modal.card.photo}
                  alt="Ảnh giải mã từ thẻ"
                />
                <div>
                  <strong>Hồ sơ sau khi applet giải mã AES</strong>
                  <pre className="profile-text">{modal.card.profile}</pre>
                </div>
              </div>
              <ProfileFields
                profile={modal.card.profile}
                record={modal.card.profileRecord}
              />
              <p className="muted">
                Các trường được ghép bằng dấu | rồi mã hóa theo đoạn, không mã
                hóa độc lập từng trường. Các byte đệm 0 cũng được mã hóa.
              </p>
              <p className="muted">
                Mỗi bản ghi: nonce 12 byte | ciphertext 200 byte | GCM tag 16
                byte. Hiển thị bản ghi đầu của từng loại dữ liệu; hồ sơ và ảnh
                bên trên đã đọc đủ các đoạn.
              </p>
              {[
                ["AID của nhân viên", modal.card.aid],
                [
                  "Hồ sơ lưu trong thẻ — bản ghi mã hóa",
                  modal.card.profileRecord,
                ],
                ["Ảnh lưu trong thẻ — bản ghi mã hóa", modal.card.photoRecord],
                ["Thử thách ngẫu nhiên — 32 byte", modal.card.challenge],
                ["Chữ ký RSA từ thẻ — 256 byte", modal.card.signature],
                [
                  "Khóa công khai đã đăng ký — X.509 / Base64",
                  modal.card.publicKey,
                ],
              ].map(([label, value]) => (
                <div key={label}>
                  <strong>{label}</strong>
                  <pre className="profile-text">{value}</pre>
                </div>
              ))}
              <p className="muted">
                Khóa AES và khóa riêng RSA không được xuất khỏi applet. Đây là
                bảo vệ dữ liệu lưu trữ và xác thực thẻ; chưa phải mã hóa đường
                truyền APDU.
              </p>
            </div>
          )}
          {modal.type === "sample" && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                mutate(
                  "/admin/sensors/" + modal.sensor.id + "/sample",
                  Object.fromEntries(new FormData(e.target)),
                  "Đã ghi số đo. Bộ mô phỏng vẫn phát số đo mỗi 10 giây.",
                );
              }}
            >
              <Field label={"Giá trị (" + modal.sensor.unit + ")"}>
                <input
                  name="value"
                  type="number"
                  step="0.1"
                  min="0"
                  required
                  defaultValue={modal.sensor.value}
                />
              </Field>
              <Button type="submit" disabled={busy} variant="full">
                Ghi số đo
              </Button>
            </form>
          )}
        </Modal>
      )}
    </div>
  );
}
const controlActions = ["PUMP", "LIGHT", "AUTO"];

function GroupEditor({ group, areas, busy, save }) {
  const [selected, setSelected] = useState(
    new Set((group?.entries || []).map((e) => e.area_id + ":" + e.action)),
  );
  function toggle(areaId, action) {
    const key = areaId + ":" + action;
    setSelected((old) => {
      const n = new Set(old);
      n.has(key) ? n.delete(key) : n.add(key);
      return n;
    });
  }
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        const f = Object.fromEntries(new FormData(e.target));
        save({
          ...f,
          id: group?.id,
          entries: [...selected].map((k) => {
            const [a, action] = k.split(":");
            return { areaId: Number(a), action };
          }),
        });
      }}
    >
      <Field label="Tên bộ quyền">
        <input name="name" required defaultValue={group?.name} />
      </Field>
      <Field label="Mô tả">
        <input name="description" defaultValue={group?.description} />
      </Field>
      <div className="info-note">
        <ShieldCheck size={18} />
        Quyền điều khiển bao gồm quyền xem cảm biến và lịch sử của khu vực. Chọn
        “Chỉ giám sát” nếu nhân viên chỉ cần theo dõi.
      </div>
      <div className="table-wrap">
        <table className="matrix">
          <thead>
            <tr>
              <th scope="col">Khu vực</th>
              {controlActions.map((op) => (
                <th scope="col" key={op}>
                  {actions[op]}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {areas.map((a) => (
              <tr key={a.id}>
                <td>
                  <strong>{a.name}</strong>
                  {!controlActions.some((op) =>
                    selected.has(a.id + ":" + op),
                  ) && (
                    <button
                      type="button"
                      className="monitor-only"
                      aria-label={"Chỉ giám sát " + a.name}
                      aria-pressed={selected.has(a.id + ":VIEW")}
                      onClick={() => toggle(a.id, "VIEW")}
                    >
                      {selected.has(a.id + ":VIEW") && (
                        <Check size={13} aria-hidden="true" />
                      )}
                      Chỉ giám sát
                    </button>
                  )}
                </td>
                {controlActions.map((op) => (
                  <td key={op}>
                    <input
                      aria-label={a.name + " " + actions[op]}
                      type="checkbox"
                      checked={selected.has(a.id + ":" + op)}
                      onChange={() => toggle(a.id, op)}
                    />
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="muted">
        Sửa bộ quyền áp dụng ngay cho {group?.members || 0} nhân viên đang sử
        dụng.
      </p>
      <Button type="submit" disabled={busy} variant="full">
        Lưu bộ quyền
      </Button>
    </form>
  );
}
function Review({ request: q, groups, busy, mutate }) {
  const [group, setGroup] = useState(""),
    [note, setNote] = useState("");
  const actionable = ["PENDING", "FAILED"].includes(q.status);
  const description = groups
    .find((g) => String(g.id) === group)
    ?.description?.trim();
  return (
    <>
      <div className="review-layout">
        <div>
          <img className="review-photo" src={q.photo} />
          <h3>{q.full_name}</h3>
          <dl>
            <dt>Tài khoản</dt>
            <dd>{q.username}</dd>
            <dt>Ngày sinh</dt>
            <dd>{String(q.dob).slice(0, 10)}</dd>
            <dt>CCCD</dt>
            <dd>{q.cccd}</dd>
            <dt>Ngày gửi</dt>
            <dd>{fmt(q.created_at)}</dd>
          </dl>
          <Badge status={q.status} />
        </div>
        <div>
          <div className="info-note">
            <Lock size={18} />
            PIN đã được cung cấp và mã hóa. Admin không xem được PIN.
          </div>
          {q.note && <div className="warning-note">{q.note}</div>}
          {actionable && (
            <>
              <Field label="Bộ quyền cấp cho nhân viên">
                <select
                  value={group}
                  onChange={(e) => setGroup(e.target.value)}
                >
                  <option value="">Chọn bộ quyền</option>
                  {groups.map((g) => (
                    <option key={g.id} value={g.id}>
                      {g.name}
                    </option>
                  ))}
                </select>
              </Field>
              {description && (
                <div className="permission-preview">{description}</div>
              )}
              <Field
                label="Ghi chú xử lý"
                hint="Bắt buộc khi từ chối hoặc yêu cầu bổ sung."
              >
                <textarea
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="Nhập lý do hoặc thông tin cần bổ sung"
                />
              </Field>
            </>
          )}
        </div>
      </div>
      {actionable && (
        <>
          <div className="modal-actions">
            <Button
              variant="secondary"
              disabled={busy || !note.trim()}
              onClick={() =>
                mutate(
                  "/admin/requests/" + q.id + "/review",
                  { status: "REVISION", note },
                  "Đã yêu cầu bổ sung",
                )
              }
            >
              Yêu cầu bổ sung
            </Button>
            <Button
              variant="danger"
              disabled={busy || !note.trim()}
              onClick={() =>
                mutate(
                  "/admin/requests/" + q.id + "/review",
                  { status: "REJECTED", note },
                  "Đã từ chối yêu cầu",
                )
              }
            >
              Từ chối
            </Button>
            <Button
              disabled={busy || !group}
              onClick={() =>
                mutate(
                  "/admin/requests/" + q.id + "/issue",
                  { groupId: Number(group) },
                  "Đã ghi và kiểm tra thẻ thành công!",
                )
              }
            >
              <CreditCard size={17} />
              {busy ? "Đang ghi và kiểm tra thẻ…" : "Duyệt và cấp thẻ"}
            </Button>
          </div>
          {busy && (
            <p className="muted">
              Tạo instance → nạp PIN, hồ sơ, ảnh → đọc lại xác minh. Vui lòng
              không đóng cửa sổ.
            </p>
          )}
        </>
      )}
    </>
  );
}
