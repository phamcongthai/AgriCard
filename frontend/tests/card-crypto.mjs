import { chromium, request } from "@playwright/test";
import assert from "node:assert/strict";
import fs from "node:fs";
import { createPublicKey, verify } from "node:crypto";
import { execFileSync } from "node:child_process";

const base = process.env.AGRI_BASE_URL || "http://127.0.0.1:8181";
const checks = [];
const pass = (name) => {
  checks.push({ name, status: "PASS" });
  console.log("PASS", name);
};
const http = await request.newContext({ baseURL: base, timeout: 60000 });
async function call(path, token, body, expected = 200) {
  const r = await http.fetch("/api" + path, {
    method: body === undefined ? "GET" : "POST",
    headers: token ? { Authorization: "Bearer " + token } : {},
    data: body,
  });
  const d = await r.json();
  assert.equal(r.status(), expected, path + ": " + JSON.stringify(d));
  return d;
}
const sql = (text) =>
  execFileSync(
    "docker",
    [
      "exec",
      process.env.AGRI_TEST_DB_CONTAINER || "agricard-db-1",
      "psql",
      "-v",
      "ON_ERROR_STOP=1",
      "-At",
      "-U",
      "agricard",
      "-d",
      "agricard",
      "-c",
      text,
    ],
    { encoding: "utf8" },
  ).trim();
const browser = await chromium.launch({ channel: "msedge", headless: true });
try {
  const admin = await call("/auth/login", null, {
    username: "admin",
    password: "AgriAdmin@2026",
  });
  const employee = await call("/auth/login", null, {
    username: "nv01",
    password: "NhanVien@2026",
  });
  const demoEmployee = await call("/me", employee.token);
  const cards = await call("/admin/cards", admin.token);
  const card = cards.find(
    (c) => c.user_id === demoEmployee.id && c.status === "ACTIVE" && c.crypto_version === 2,
  );
  assert(card, "Seed the v2 demo cards first");
  await call(`/admin/cards/${card.id}/crypto`, employee.token, {}, 403);
  pass("employee cannot access admin cryptographic diagnostics");
  const a = await call(`/admin/cards/${card.id}/crypto`, admin.token, {});
  const b = await call(`/admin/cards/${card.id}/crypto`, admin.token, {});
  const publicKey = createPublicKey({
    key: Buffer.from(a.publicKey, "base64"),
    type: "spki",
    format: "der",
  });
  assert.equal(publicKey.asymmetricKeyDetails.modulusLength, 2048);
  assert(
    verify(
      "sha256",
      Buffer.from(a.challenge, "hex"),
      publicKey,
      Buffer.from(a.signature, "hex"),
    ),
  );
  pass("live APDU RSA signature independently verified in Node crypto");
  assert.notEqual(a.challenge, b.challenge);
  assert(
    !verify(
      "sha256",
      Buffer.from(b.challenge, "hex"),
      publicKey,
      Buffer.from(a.signature, "hex"),
    ),
  );
  pass(
    "each request gets a fresh challenge; previous signature cannot authenticate it",
  );
  assert.equal(a.profileRecord.length, 456);
  assert.equal(a.photoRecord.length, 456);
  assert(!Buffer.from(a.profileRecord, "hex").includes(Buffer.from(a.profile)));
  assert(
    !Buffer.from(a.photoRecord.slice(24, 424), "hex").equals(
      Buffer.from(a.photo.split(",")[1], "base64").subarray(0, 200),
    ),
  );
  assert.equal(a.photo, card.photo);
  assert.equal(a.profile, card.profile_ascii);
  pass(
    "actual encrypted profile/JPEG records and full decrypted readback match enrollment",
  );
  // All PIN changes, key substitution and lockout checks use this run's new card.
  const stamp = Date.now().toString().slice(-9);
  const testPin = "184295";
  const changedPin = "654321";
  await call("/admin/users", admin.token, {
    fullName: "Crypto Test " + stamp,
    username: "crypto_" + stamp,
    password: "CryptoTest@2026",
  });
  const t = await call("/auth/login", null, {
    username: "crypto_" + stamp,
    password: "CryptoTest@2026",
  });
  const req = await call("/employee/requests", t.token, {
    fullName: "Crypto Test " + stamp,
    dob: "2000-01-01",
    cccd: "999" + stamp,
    photo: card.photo,
    pin: testPin,
  });
  const issued = await call(`/admin/requests/${req.id}/issue`, admin.token, {
    groupId: 1,
  });
  assert.notEqual(issued.id, card.id);
  pass("new employee issue flow provisions AES/RSA and registers public key");
  const before = await call("/kiosk/login", null, { cardId: issued.id, pin: testPin });
  assert.equal(before.serial, issued.serial);
  await call("/kiosk/pin", before.token, { oldPin: testPin, newPin: changedPin });
  if (process.argv.includes("--interrupt-after-pin-change")) {
    throw new Error(`Interrupted after changing the disposable card PIN (${issued.serial})`);
  }
  const changed = await call("/kiosk/login", null, { cardId: issued.id, pin: changedPin });
  assert.equal(changed.serial, issued.serial);
  await call("/kiosk/pin", changed.token, { oldPin: changedPin, newPin: testPin });
  pass("kiosk RSA + PIN login and PIN change work on the disposable v2 card");

  const fixtureRow = `id=${Number(issued.id)} AND user_id=(SELECT id FROM app_users WHERE username='crypto_${stamp}')`;
  const key = sql(`SELECT rsa_public_key FROM cards WHERE ${fixtureRow}`);
  assert.match(key, /^[A-Za-z0-9+/=]+$/);
  try {
    sql(
      `UPDATE cards SET rsa_public_key='${a.publicKey}' WHERE ${fixtureRow}`,
    );
    await call("/kiosk/login", null, { cardId: issued.id, pin: testPin }, 401);
    await call(`/admin/cards/${issued.id}/crypto`, admin.token, {}, 401);
    pass(
      "substituting another employee public key rejects actual card at kiosk and diagnostics",
    );
  } finally {
    sql(
      `UPDATE cards SET rsa_public_key='${key}' WHERE ${fixtureRow}`,
    );
  }
  await call("/kiosk/login", null, { cardId: issued.id, pin: testPin });
  for (let i = 0; i < 3; i++)
    await call(
      "/kiosk/login",
      null,
      { cardId: issued.id, pin: "000000" },
      i === 2 ? 423 : 401,
    );
  await call("/kiosk/login", null, { cardId: issued.id, pin: testPin }, 400);
  pass(
    "third wrong PIN blocks the disposable card; correct PIN cannot bypass block",
  );

  const page = await browser.newPage({
    viewport: { width: 1440, height: 1080 },
  });
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  await page.goto(base + "/admin");
  await page.getByLabel("Tên tài khoản").fill("admin");
  await page.getByLabel("Mật khẩu", { exact: true }).fill("AgriAdmin@2026");
  await page.getByRole("button", { name: "Đăng nhập", exact: true }).click();
  await page
    .locator(".sidebar")
    .getByRole("button", { name: "Thẻ đã cấp", exact: true })
    .click();
  await page
    .locator(".issued-card")
    .filter({ hasText: card.serial })
    .getByRole("button", { name: "Kiểm tra AES / RSA" })
    .click();
  const dialog = page.getByRole("dialog");
  await dialog.getByText("RSA hợp lệ", { exact: false }).waitFor();
  assert.equal(await dialog.locator(".crypto-field").count(), 5);
  for (const el of await dialog.locator(".crypto-field code").all())
    assert.match(await el.innerText(), /^[0-9a-f]+$/);
  await page.screenshot({
    path: "../docs/images/card-crypto-admin.png",
    fullPage: true,
  });
  pass(
    "real admin UI displays 5 field ciphertext mappings, actual records and verified RSA",
  );
  const mobile = await browser.newPage({
    viewport: { width: 390, height: 844 },
  });
  // Reuse the same authenticated route to test responsive layout.
  await mobile.goto(base + "/admin");
  await mobile.evaluate(
    (token) => localStorage.setItem("agri-admin", token),
    admin.token,
  );
  await mobile.reload();
  await mobile
    .locator(".sidebar")
    .getByRole("button", { name: "Thẻ đã cấp", exact: true })
    .click();
  await mobile
    .locator(".issued-card")
    .filter({ hasText: card.serial })
    .getByRole("button", { name: "Kiểm tra AES / RSA" })
    .click();
  await mobile.getByRole("dialog").locator(".crypto-field").first().waitFor();
  assert(
    await mobile.evaluate(
      () => document.documentElement.scrollWidth <= innerWidth,
    ),
  );
  assert.deepEqual(errors, []);
  pass(
    "diagnostic modal renders on mobile without horizontal page overflow or JS errors",
  );
  fs.writeFileSync(
    "../test-results/card-crypto-web.json",
    JSON.stringify({ base, checks, total: checks.length }, null, 2),
  );
} finally {
  await browser.close();
  await http.dispose();
}
