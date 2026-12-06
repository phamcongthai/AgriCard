import { chromium, request } from "@playwright/test";
import assert from "node:assert/strict";
import fs from "node:fs";
import { X509Certificate, createHash } from "node:crypto";

const base = "https://localhost:8443";
const certificate = new X509Certificate(fs.readFileSync(new URL("../../data/security/web/web.crt", import.meta.url)));
const pin = createHash("sha256").update(certificate.publicKey.export({ type: "spki", format: "der" })).digest("base64");
// Browser trusts only this local demo public key. API tests still use normal CA validation.
const browser = await chromium.launch({ channel: "msedge", headless: true, args: [`--ignore-certificate-errors-spki-list=${pin}`] });
const http = await request.newContext({ baseURL: base });
const errors = [], checks = [];
const pass = (name) => { checks.push(name); console.log("PASS", name); };
const screenshot = (page, name) => page.screenshot({ path: new URL(`../../docs/images/${name}.png`, import.meta.url).pathname.replace(/^\//, ""), fullPage: true });
try {
  const admin = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
  admin.on("pageerror", (error) => errors.push(error.message));
  await admin.goto(base + "/admin");
  await admin.getByLabel("Tên tài khoản").fill("admin");
  await admin.getByLabel("Mật khẩu", { exact: true }).fill("AgriAdmin@2026");
  await admin.getByRole("button", { name: "Đăng nhập", exact: true }).click();
  await admin.getByRole("button", { name: "Bộ quyền", exact: true }).waitFor();
  await screenshot(admin, "security-admin");
  assert.equal(await admin.evaluate(() => Object.values(localStorage).some((v) => v.length > 50)), false);
  pass("Admin logs in over HTTPS; token not persisted in browser storage");
  await admin.getByRole("button", { name: "Bộ quyền", exact: true }).click();
  await admin.getByRole("button", { name: "Tạo bộ quyền", exact: true }).waitFor();
  await screenshot(admin, "security-permissions");
  pass("Permission administration renders without runtime errors");
  await admin.reload();
  await admin.getByRole("button", { name: "Đăng nhập", exact: true }).waitFor();
  pass("Reload requires reauthentication; no persistent bearer token");

  const response = await http.get("/api/kiosk/cards");
  assert.equal(response.status(), 200);
  const card = (await response.json()).find((c) => c.full_name === "Security Test");
  assert.ok(card);
  const kiosk = await browser.newPage({ viewport: { width: 1440, height: 1100 } });
  kiosk.on("pageerror", (error) => errors.push(error.message));
  await kiosk.goto(base + "/kiosk");
  await kiosk.getByRole("button", { name: "Kết nối thẻ ảo", exact: true }).click();
  await kiosk.getByLabel("Chọn thẻ ảo").selectOption(String(card.id));
  await kiosk.getByLabel("PIN thẻ", { exact: true }).fill("123456");
  const loginResponse = kiosk.waitForResponse((r) => r.url().endsWith("/api/kiosk/login") && r.request().method() === "POST");
  await kiosk.getByRole("button", { name: "Xác thực thẻ", exact: true }).click();
  const kioskToken = (await (await loginResponse).json()).token;
  await kiosk.getByRole("heading", { name: "Chăm sóc khu vực được cấp" }).waitFor({ timeout: 60000 });
  pass("Kiosk UI authenticates actual virtual card using PIN and cryptographic proof");
  const control = kiosk.locator(".control-device").first();
  const toggle = control.getByRole("button", { name: /^(Bật|Tắt)$/ });
  const previous = await toggle.innerText();
  const commandResponse = kiosk.waitForResponse((r) => r.url().endsWith("/command") && r.request().method() === "POST");
  await toggle.click();
  const command = await (await commandResponse).json();
  assert.ok(command.id);
  let status;
  for (let i = 0; i < 20; i++) {
    const logs = await http.get("/api/kiosk/logs/1", { headers: { Authorization: `Bearer ${kioskToken}` } });
    status = (await logs.json()).find((l) => l.id === command.id)?.status;
    if (status !== "SENT") break;
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
  assert.equal(status, "SUCCESS", "The NEW command, not a historical ACK, must succeed");
  await control.getByRole("button", { name: previous === "Bật" ? "Tắt" : "Bật", exact: true }).waitFor({ timeout: 15000 });
  await kiosk.waitForTimeout(7000); // allow toast to close and audit polling to render the new result
  await screenshot(kiosk, "security-kiosk-mqtt");
  pass("Kiosk command receives MQTT ACK and shows audit result");
  await kiosk.getByRole("button", { name: "Hoàn tất", exact: true }).click();
  await kiosk.getByRole("button", { name: "Kết nối thẻ ảo", exact: true }).waitFor();
  assert.deepEqual(errors, []);
  pass("Logout clears kiosk session; no JavaScript errors");
  fs.writeFileSync(new URL("../../test-results/security-web.json", import.meta.url), JSON.stringify({ status: "PASS", checks }, null, 2));
} finally {
  await http.dispose();
  await browser.close();
}
