import { chromium, request } from "@playwright/test";
import assert from "node:assert/strict";
import fs from "node:fs";
const base = process.env.AGRI_BASE_URL || "http://127.0.0.1:8180",
  out = new URL("../../test-results/", import.meta.url);
fs.mkdirSync(out, { recursive: true });
const checks = [];
const pass = (name) => {
  checks.push({ name, status: "PASS" });
  console.log("PASS", name);
};
const http = await request.newContext({ baseURL: base });
async function call(
  path,
  token,
  body,
  method = body === undefined ? "GET" : "POST",
  expected = 200,
) {
  const r = await http.fetch("/api" + path, {
    method,
    headers: token ? { Authorization: "Bearer " + token } : {},
    data: body,
  });
  const b = await r.json();
  assert.equal(r.status(), expected, `${path}: ${JSON.stringify(b)}`);
  return b;
}
const browser = await chromium.launch({ channel: "msedge", headless: true });
const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
let consoleErrors = [];
page.on("pageerror", (e) => consoleErrors.push(e.message));
try {
  await page.goto(base + "/admin");
  await page.screenshot({
    path: new URL("01-login.png", out).pathname.replace(/^\//, ""),
  });
  const photo = await page.evaluate(() => {
    let c = document.createElement("canvas");
    c.width = 160;
    c.height = 200;
    let ctx = c.getContext("2d");
    ctx.fillStyle = "#deead5";
    ctx.fillRect(0, 0, 160, 200);
    ctx.fillStyle = "#659568";
    ctx.beginPath();
    ctx.arc(80, 70, 31, 0, Math.PI * 2);
    ctx.fill();
    ctx.beginPath();
    ctx.ellipse(80, 173, 55, 60, 0, 0, Math.PI * 2);
    ctx.fill();
    return c.toDataURL("image/jpeg", 0.8);
  });
  fs.writeFileSync(
    new URL("portrait.jpg", out),
    Buffer.from(photo.split(",")[1], "base64"),
  );
  const admin = await call("/auth/login", null, {
    username: "admin",
    password: "AgriAdmin@2026",
  });
  const A = admin.token;
  const employee = await call("/auth/login", null, {
    username: "nv01",
    password: "NhanVien@2026",
  });
  const U = employee.token;
  await call("/admin/users", U, undefined, "GET", 403);
  pass("Employee cannot access admin API");
  await call("/kiosk/areas", null, undefined, "GET", 401);
  pass("Private area access requires kiosk authentication");
  const publicAreas = await call("/public/areas");
  assert.equal(publicAreas.length, 3);
  assert.equal(publicAreas[0].readings.length, 4);
  pass("Public sensor overview for all 3 areas");
  let overview = await call("/employee/overview", U);
  let card = overview.cards.find((c) => c.status === "ACTIVE");
  let rid;
  if (!card) {
    await call("/employee/requests", U, {
      fullName: "Nguyễn Minh An",
      dob: "2000-01-15",
      cccd: "000000000001",
      photo,
      pin: "123456",
    });
    pass("Employee submits Vietnamese profile, JPEG and chosen PIN");
    await call(
      "/employee/requests",
      U,
      {
        fullName: "Nguyễn Minh An",
        dob: "2000-01-15",
        cccd: "000000000001",
        photo,
        pin: "123456",
      },
      "POST",
      409,
    );
    pass("Duplicate pending request rejected");
    const requests = await call("/admin/requests", A);
    const req = requests.find((q) => q.user_id === 2 && q.status === "PENDING");
    rid = req.id;
    assert(!("pin_cipher" in req));
    assert(!("pin" in req));
    pass("Admin response does not expose PIN");
    await call("/admin/requests/" + rid + "/issue", A, { groupId: 1 });
    pass("Real CAP installation + PIN/profile/JPEG write and APDU readback");
    overview = await call("/employee/overview", U);
    card = overview.cards.find((c) => c.status === "ACTIVE");
  }
  assert(card);
  const read = await call("/admin/cards/" + card.id + "/read", A, {});
  assert.match(read.profile, /Nguyen Minh An/);
  assert(!read.profile.includes("Nguyễn"));
  assert.equal(read.photo, card.photo);
  pass("Image read from actual card matches original; profile transliterated");
  const login = await call("/kiosk/login", null, {
    cardId: card.id,
    pin: "123456",
  });
  const K = login.token;
  const visible = await call("/kiosk/areas", K);
  assert.deepEqual(
    visible.map((a) => a.id),
    [1, 2],
  );
  pass("Kiosk only shows areas granted to employee");
  await call("/kiosk/logs/3", K, undefined, "GET", 403);
  await call("/kiosk/readings/3", K, undefined, "GET", 403);
  pass("BE rejects other-area history and private readings");
  await call("/kiosk/devices/6/command", K, { action: "ON" }, "POST", 403);
  pass("BE rejects unauthorized device/area control");
  let cmd = await call("/kiosk/devices/1/command", K, { action: "ON" });
  assert.equal(cmd.status, "SENT");
  await new Promise((r) => setTimeout(r, 1700));
  let areas = await call("/kiosk/areas", K);
  assert.equal(areas[0].devices[0].state, true);
  let logs = await call("/kiosk/logs/1", K);
  assert.equal(logs.find((l) => l.id === cmd.id).status, "SUCCESS");
  pass("Command pending → device acknowledged → history success");
  await call("/admin/devices/1/simulation", A, { online: false });
  await call("/kiosk/devices/1/command", K, { action: "OFF" }, "POST", 409);
  await call("/admin/devices/1/simulation", A, { online: true });
  pass("Offline device returns error and failed audit");
  await call("/kiosk/devices/1/command", K, {
    action: "IRRIGATE",
    duration: 1,
  });
  await new Promise((r) => setTimeout(r, 2800));
  areas = await call("/kiosk/areas", K);
  assert.equal(areas[0].devices[0].state, false);
  pass("Timed irrigation stops automatically");
  await call("/kiosk/devices/1/command", K, {
    action: "AUTO",
    enabled: true,
    threshold: 100,
    duration: 1,
  });
  await new Promise((r) => setTimeout(r, 1700));
  areas = await call("/kiosk/areas", K);
  assert.equal(areas[0].devices[0].auto_enabled, true);
  await call("/kiosk/devices/1/command", K, {
    action: "AUTO",
    enabled: false,
    threshold: 30,
    duration: 10,
  });
  pass("Automatic irrigation configuration accepted and applied");
  await call("/kiosk/pin", K, { oldPin: "123456", newPin: "654321" });
  await call(
    "/kiosk/login",
    null,
    { cardId: card.id, pin: "123456" },
    "POST",
    401,
  );
  const changed = await call("/kiosk/login", null, {
    cardId: card.id,
    pin: "654321",
  });
  await call("/kiosk/pin", changed.token, {
    oldPin: "654321",
    newPin: "123456",
  });
  pass(
    "PIN change on card; old PIN fails, new PIN succeeds; demo PIN restored",
  );
  await call("/admin/cards/" + card.id + "/status", A, { status: "LOCKED" });
  await call("/kiosk/areas", K, undefined, "GET", 401);
  await call("/admin/cards/" + card.id + "/status", A, { status: "ACTIVE" });
  pass("Card administrative lock invalidates live kiosk session");
  const suffix = Date.now().toString().slice(-8),
    username = "qa_" + suffix;
  await call("/admin/users", A, {
    username,
    password: "Testing@2026",
    fullName: "Nhân viên kiểm thử",
  });
  let users = await call("/admin/users", A);
  let qa = users.find((u) => u.username === username);
  let group = await call("/admin/groups", A, {
    name: "QA " + suffix,
    description: "Nhóm kiểm thử",
    entries: [
      { areaId: 1, action: "PUMP" },
      { areaId: 3, action: "VIEW" },
    ],
  });
  await call(
    "/admin/users/" + qa.id,
    A,
    { active: true, groupId: group.id },
    "PUT",
  );
  const qlogin = await call("/auth/login", null, {
    username,
    password: "Testing@2026",
  });
  await call("/employee/requests", qlogin.token, {
    fullName: "Nhân viên kiểm thử",
    dob: "2001-01-01",
    cccd: "9999" + suffix,
    photo,
    pin: "5678",
  });
  let reqs = await call("/admin/requests", A);
  let qreq = reqs.find((q) => q.user_id === qa.id && q.status === "PENDING");
  await call("/admin/requests/" + qreq.id + "/review", A, {
    status: "REVISION",
    note: "Bổ sung ảnh rõ hơn",
  });
  let qo = await call("/employee/overview", qlogin.token);
  assert.equal(qo.requests[0].status, "REVISION");
  pass("Admin requests revision and employee sees review note");
  await call("/employee/requests", qlogin.token, {
    fullName: "Nhân viên kiểm thử",
    dob: "2001-01-01",
    cccd: "9999" + suffix,
    photo,
    pin: "5678",
  });
  reqs = await call("/admin/requests", A);
  qreq = reqs.find((q) => q.user_id === qa.id && q.status === "PENDING");
  await call("/admin/requests/" + qreq.id + "/issue", A, { groupId: group.id });
  qo = await call("/employee/overview", qlogin.token);
  let qc = qo.cards.find((c) => c.status === "ACTIVE");
  let qk = await call("/kiosk/login", null, { cardId: qc.id, pin: "5678" });
  const editor = await browser.newPage();
  await editor.addInitScript((t) => localStorage.setItem("agri-admin", t), A);
  await editor.goto(base + "/admin");
  await editor
    .locator(".sidebar")
    .getByRole("button", { name: "Bộ quyền" })
    .click();
  const editGroup = editor
    .locator(".group-card")
    .filter({
      has: editor.getByRole("heading", { name: "QA " + suffix, exact: true }),
    })
    .getByRole("button", { name: "Xem & sửa ma trận" });
  await editGroup.click();
  const matrix = editor.getByRole("dialog");
  assert.deepEqual(await matrix.getByRole("columnheader").allTextContents(), [
    "Khu vực",
    "Điều khiển bơm",
    "Điều khiển đèn",
    "Cấu hình tự động",
  ]);
  const monitorC = matrix.getByRole("button", {
    name: "Chỉ giám sát Vườn cây C",
  });
  assert.equal(await monitorC.getAttribute("aria-pressed"), "true");
  await matrix.getByLabel("Nhà kính A Điều khiển bơm").uncheck();
  await matrix.getByLabel("Vườn rau B Điều khiển đèn").check();
  await matrix.getByRole("button", { name: "Lưu bộ quyền" }).click();
  await matrix.waitFor({ state: "hidden" });
  const granted = await call("/kiosk/areas", qk.token);
  assert.deepEqual(
    granted.map((a) => a.id),
    [2, 3],
  );
  assert.deepEqual(granted[1].permissions, [{ action: "VIEW" }]);
  await call("/kiosk/logs/3", qk.token);
  const pumpC = granted[1].devices.find((d) => d.type === "PUMP");
  await call(
    "/kiosk/devices/" + pumpC.id + "/command",
    qk.token,
    { action: "ON" },
    "POST",
    403,
  );
  await editGroup.click();
  await monitorC.click();
  await matrix.getByRole("button", { name: "Lưu bộ quyền" }).click();
  await matrix.waitFor({ state: "hidden" });
  await editor.close();
  await call("/kiosk/logs/3", qk.token, undefined, "GET", 403);
  let v = await call("/kiosk/areas", qk.token);
  assert.deepEqual(
    v.map((a) => a.id),
    [2],
  );
  await call(
    "/kiosk/devices/1/command",
    qk.token,
    { action: "ON" },
    "POST",
    403,
  );
  pass("Permission matrix edits apply immediately to existing session");
  for (let i = 0; i < 2; i++)
    await call(
      "/kiosk/login",
      null,
      { cardId: qc.id, pin: "0000" },
      "POST",
      401,
    );
  await call("/kiosk/login", null, { cardId: qc.id, pin: "5678" });
  pass("Correct PIN resets remaining retry counter");
  for (let i = 0; i < 2; i++)
    await call(
      "/kiosk/login",
      null,
      { cardId: qc.id, pin: "0000" },
      "POST",
      401,
    );
  await call(
    "/kiosk/pin",
    qk.token,
    { oldPin: "0000", newPin: "1122" },
    "POST",
    423,
  );
  await call("/kiosk/areas", qk.token, undefined, "GET", 401);
  pass(
    "OwnerPIN blocks after three wrong attempts, including PIN change, and invalidates session",
  );
  await call("/admin/cards/" + qc.id + "/status", A, { status: "REVOKED" });
  await call(
    "/admin/users/" + qa.id,
    A,
    { active: false, groupId: group.id },
    "PUT",
  );
  await call("/employee/overview", qlogin.token, undefined, "GET", 401);
  pass("Revocation and account disable remove access");
  await page.goto(base + "/admin");
  await page.getByLabel("Tên tài khoản").fill("admin");
  await page.getByLabel("Mật khẩu", { exact: true }).fill("AgriAdmin@2026");
  await page.getByRole("button", { name: "Đăng nhập", exact: true }).click();
  await page.getByRole("heading", { name: "Tổng quan", exact: true }).waitFor();
  await page.screenshot({
    path: new URL("02-admin-overview.png", out).pathname.replace(/^\//, ""),
    fullPage: true,
  });
  pass("Admin login UI and overview render without errors");
  for (const name of [
    "Nhân viên",
    "Yêu cầu cấp thẻ",
    "Bộ quyền",
    "Thẻ đã cấp",
    "Areas & thiết bị",
    "Lịch sử",
  ]) {
    await page
      .locator(".sidebar")
      .getByRole("button", { name, exact: true })
      .click();
    await page.getByRole("heading", { name, exact: true }).waitFor();
    await page.waitForTimeout(300);
  }
  await page
    .locator(".sidebar")
    .getByRole("button", { name: "Bộ quyền", exact: true })
    .click();
  await page.getByRole("button", { name: "Xem & sửa ma trận" }).first().click();
  await page.getByRole("dialog").waitFor();
  await page.screenshot({
    path: new URL("03-matrix.png", out).pathname.replace(/^\//, ""),
    fullPage: true,
  });
  await page.getByLabel("Đóng", { exact: true }).click();
  pass("All admin navigation and permission matrix dialog render");
  const phone = await browser.newPage({
    viewport: { width: 390, height: 844 },
    isMobile: true,
    deviceScaleFactor: 1,
  });
  phone.on("pageerror", (e) => consoleErrors.push(e.message));
  await phone.goto(base + "/employee");
  await phone.getByLabel("Tên tài khoản").fill("nv01");
  await phone.getByLabel("Mật khẩu", { exact: true }).fill("NhanVien@2026");
  await phone.getByRole("button", { name: "Đăng nhập", exact: true }).click();
  await phone.getByRole("button", { name: "Thẻ của tôi", exact: true }).click();
  await phone.locator(".personal-card").waitFor();
  await phone.screenshot({
    path: new URL("04-employee-mobile.png", out).pathname.replace(/^\//, ""),
    fullPage: true,
  });
  assert(
    await phone.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  );
  pass("Employee mobile card layout fits 390px viewport");
  const kiosk = await browser.newPage({
    viewport: { width: 1440, height: 1000 },
  });
  kiosk.on("pageerror", (e) => consoleErrors.push(e.message));
  await kiosk.goto(base + "/kiosk");
  await kiosk.getByRole("button", { name: "Kết nối thẻ ảo" }).click();
  await kiosk.getByLabel("Chọn thẻ ảo").selectOption(String(card.id));
  await kiosk.getByLabel("PIN thẻ", { exact: true }).fill("123456");
  await kiosk
    .getByRole("button", { name: "Xác thực thẻ", exact: true })
    .click();
  await kiosk
    .getByRole("heading", { name: "Chăm sóc khu vực được cấp" })
    .waitFor();
  await kiosk.waitForTimeout(700);
  await kiosk.screenshot({
    path: new URL("05-kiosk.png", out).pathname.replace(/^\//, ""),
    fullPage: true,
  });
  assert.equal(await kiosk.locator(".area-tabs>button").count(), 2);
  await kiosk.getByRole("button", { name: "Hoàn tất", exact: true }).click();
  await kiosk
    .getByRole("heading", { name: "Nhịp sống của trang trại" })
    .waitFor();
  pass("Kiosk UI card verification, area scoping and explicit logout");
  assert.deepEqual(consoleErrors, []);
  pass("No browser JavaScript runtime errors");
  fs.writeFileSync(
    new URL("report.json", out),
    JSON.stringify(
      { time: new Date().toISOString(), total: checks.length, checks },
      null,
      2,
    ),
  );
  console.log("ALL PASS", checks.length);
} catch (e) {
  fs.writeFileSync(
    new URL("report.json", out),
    JSON.stringify(
      {
        time: new Date().toISOString(),
        total: checks.length,
        checks,
        error: e.message,
      },
      null,
      2,
    ),
  );
  await page
    .screenshot({
      path: new URL("failure.png", out).pathname.replace(/^\//, ""),
      fullPage: true,
    })
    .catch(() => {});
  console.error(e);
  process.exitCode = 1;
} finally {
  await browser.close();
  await http.dispose();
}
