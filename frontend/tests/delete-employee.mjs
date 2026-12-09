import { chromium, expect } from "@playwright/test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";

const base = process.env.AGRI_BASE_URL;
if (!base)
  throw new Error(
    "Set AGRI_BASE_URL to a disposable stack with a card simulator.",
  );
const username = "delete_" + randomUUID().slice(0, 8);
const fullName = "Kiểm thử xóa nhân viên";
const password = randomUUID();
const profile = {
  fullName,
  dob: "2000-01-01",
  cccd: String(Date.now()).slice(-12),
  pin: "004321",
  photo:
    "data:image/jpeg;base64," +
    readFileSync(
      new URL("../../demo/portraits/nv01.jpg", import.meta.url),
    ).toString("base64"),
};

async function api(path, token, { method = "GET", body, status = 200 } = {}) {
  const response = await fetch(base + "/api" + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(token && { Authorization: "Bearer " + token }),
    },
    body: JSON.stringify(body),
  });
  assert.equal(response.status, status, method + " " + path);
  return response.json();
}
const post = (path, token, body, status) =>
  api(path, token, { method: "POST", body, status });
const login = async (username, password) =>
  (await post("/auth/login", null, { username, password })).token;
const admin = await login(
  "admin",
  process.env.AGRI_ADMIN_PASSWORD || "AgriAdmin@2026",
);
const adminId = (await api("/me", admin)).id;
const initial = await api("/admin/overview", admin);
const [group] = await api("/admin/groups", admin);
await post("/admin/users", admin, { username, fullName, password });
const employee = await login(username, password);
const uid = (await api("/me", employee)).id;
const target = "/admin/users/" + uid;
await api(target, null, { method: "DELETE", status: 401 });
await api(target, employee, { method: "DELETE", status: 403 });
await api("/admin/users/" + adminId, admin, { method: "DELETE", status: 403 });

const request = await post("/employee/requests", employee, profile);
const card = await post("/admin/requests/" + request.id + "/issue", admin, {
  groupId: group.id,
});
const kiosk = (
  await post("/kiosk/login", null, { cardId: card.id, pin: profile.pin })
).token;
const browser = await chromium.launch({ channel: "msedge", headless: true });
try {
  const page = await browser.newPage();
  await page.addInitScript(
    (token) => localStorage.setItem("agri-admin", token),
    admin,
  );
  await page.goto(base + "/admin");
  await page
    .locator(".sidebar")
    .getByRole("button", { name: "Nhân viên", exact: true })
    .click();
  const row = (username) =>
    page
      .getByRole("row")
      .filter({ has: page.getByRole("cell", { name: username, exact: true }) });
  await expect(row("admin")).toBeVisible();
  await expect(row("admin").getByRole("button", { name: /Xóa/ })).toHaveCount(
    0,
  );
  const remove = row(username).getByRole("button", { name: /Xóa nhân viên/ });
  const dialog = page.getByRole("dialog", { name: "Xóa nhân viên" });
  await remove.click();
  await expect(dialog).toContainText(fullName);
  await expect(dialog).toContainText(username);
  await dialog.getByRole("button", { name: "Hủy" }).click();
  await expect(dialog).toBeHidden();
  assert((await api("/kiosk/areas", kiosk)).length > 0);
  assert.equal((await api("/me", employee)).id, uid);
  await remove.click();
  await dialog
    .getByRole("button", { name: "Xóa nhân viên", exact: true })
    .click();
  await expect(dialog).toBeHidden();
  await expect(row(username)).toHaveCount(0);
} finally {
  await browser.close();
}
await api("/me", employee, { status: 401 });
await api("/kiosk/areas", kiosk, { status: 401 });
await post("/auth/login", null, { username, password }, 401);
await post("/kiosk/login", null, { cardId: card.id, pin: profile.pin }, 400);
assert(!(await api("/kiosk/cards")).some((c) => c.id === card.id));
assert.equal(
  (await api("/admin/cards", admin)).find((c) => c.id === card.id).status,
  "REVOKED",
);
assert.equal(
  (await api("/admin/requests", admin)).find((r) => r.id === request.id).status,
  "ISSUED",
);
await post(
  "/admin/cards/" + card.id + "/status",
  admin,
  { status: "ACTIVE" },
  400,
);
await api(target, admin, {
  method: "PUT",
  body: { active: true },
  status: 404,
});
await api(target, admin, { method: "DELETE", status: 404 });
const logs = await api("/admin/logs", admin);
assert(
  logs.some(
    (l) =>
      l.action === "CARD_LOGIN" &&
      l.user_id === uid &&
      l.full_name === fullName,
  ),
);
assert.equal(
  logs.filter(
    (l) =>
      l.action === "USER_DELETE" &&
      l.user_id === adminId &&
      l.detail.includes(username),
  ).length,
  1,
);
assert.equal(
  (await api("/admin/groups", admin)).find((g) => g.id === group.id).members,
  group.members,
);
console.log(
  "PASS admin confirmation, cancel, access revocation, audit and stale actions",
);

const newPassword = randomUUID();
await post("/admin/users", admin, {
  username,
  fullName,
  password: newPassword,
});
const replacement = await login(username, newPassword);
const fresh = await api("/me", replacement);
assert.notEqual(fresh.id, uid);
assert.equal(fresh.group_id, null);
await post("/auth/login", null, { username, password }, 401);
const pending = await post("/employee/requests", replacement, profile);
await api("/admin/users/" + fresh.id, admin, { method: "DELETE" });
assert.equal(
  (await api("/admin/requests", admin)).find((r) => r.id === pending.id).status,
  "REJECTED",
);
await post(
  "/admin/requests/" + pending.id + "/issue",
  admin,
  { groupId: group.id },
  400,
);
const final = await api("/admin/overview", admin);
for (const key of ["users", "cards", "pending"])
  assert.equal(final[key], initial[key], key);
console.log(
  "PASS fresh identity on username reuse, pending request closure and overview counts",
);
