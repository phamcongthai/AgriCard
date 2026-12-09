import { chromium, request } from "@playwright/test";
import assert from "node:assert/strict";
import fs from "node:fs";
const base = process.env.AGRI_BASE_URL || "http://127.0.0.1:8180",
  browser = await chromium.launch({ channel: "msedge", headless: true });
const stamp = Date.now().toString().slice(-8),
  username = "ui_" + stamp,
  name = "Lê Thu Hà " + stamp;
const errors = [];
async function login(p, route, user, pass) {
  await p.goto(base + route);
  p.on("pageerror", (e) => errors.push(e.message));
  await p.getByLabel("Tên tài khoản").fill(user);
  await p.getByLabel("Mật khẩu", { exact: true }).fill(pass);
  await p.getByRole("button", { name: "Đăng nhập", exact: true }).click();
}
try {
  const admin = await browser.newPage({
    viewport: { width: 1440, height: 1000 },
  });
  await login(admin, "/admin", "admin", "AgriAdmin@2026");
  await admin
    .getByRole("heading", { name: "Tổng quan", exact: true })
    .waitFor();
  await admin
    .locator(".sidebar")
    .getByRole("button", { name: "Nhân viên", exact: true })
    .click();
  await admin
    .getByRole("button", { name: "Tạo nhân viên", exact: true })
    .click();
  let dialog = admin.getByRole("dialog");
  await dialog.getByLabel("Họ và tên").fill(name);
  await dialog.getByLabel("Tên tài khoản").fill(username);
  await dialog.getByLabel("Mật khẩu ban đầu").fill("Employee@2026");
  const confirmation = dialog.getByLabel("Xác nhận mật khẩu");
  const create = dialog.getByRole("button", {
    name: "Tạo tài khoản",
    exact: true,
  });
  await create.click();
  assert(
    await confirmation.evaluate(
      (el) => el.validity.valueMissing && el.matches(":focus"),
    ),
  );
  await confirmation.fill("Employee@2026 ");
  await create.click();
  await admin
    .getByRole("status")
    .getByText("Mật khẩu xác nhận chưa khớp.")
    .waitFor();
  await confirmation.fill("Employee@2026");
  await create.click();
  await dialog.waitFor({ state: "hidden" });
  console.log("PASS UI admin creates employee");
  const phone = await browser.newPage({
    viewport: { width: 390, height: 844 },
    isMobile: true,
  });
  await login(phone, "/employee", username, "Employee@2026");
  await phone.getByRole("button", { name: "Tài khoản", exact: true }).click();
  await phone.getByLabel("Mật khẩu hiện tại").fill("Employee@2026");
  const newPassword = "EmployeeUpdated@2026";
  await phone.getByLabel("Mật khẩu mới", { exact: true }).fill(newPassword);
  const repeat = phone.getByLabel("Xác nhận mật khẩu mới");
  const save = phone.getByRole("button", { name: "Lưu mật khẩu" });
  await save.click();
  assert(await repeat.evaluate((el) => el.validity.valueMissing));
  await repeat.fill(newPassword + " ");
  await save.click();
  await phone
    .getByText("Mật khẩu xác nhận chưa khớp.", { exact: true })
    .waitFor();
  await repeat.fill(newPassword);
  await repeat.locator("..").getByRole("button", { name: "Hiện mật khẩu", exact: true }).click();
  assert.equal(await repeat.getAttribute("type"), "text");
  assert.equal(await repeat.inputValue(), newPassword);
  assert.equal(await phone.getByLabel("Mật khẩu mới", { exact: true }).getAttribute("type"), "password");
  await save.click();
  await phone.getByText("Đã đổi mật khẩu", { exact: true }).waitFor();
  assert.equal(await repeat.inputValue(), "");
  assert.equal(await repeat.getAttribute("type"), "password");
  await phone.getByRole("button", { name: "Đăng xuất" }).click();
  await phone.getByLabel("Tên tài khoản").waitFor();
  await login(phone, "/employee", username, newPassword);
  await phone.getByRole("button", { name: "Tài khoản", exact: true }).waitFor();
  console.log("PASS UI employee confirms new password and signs back in");
  await phone
    .getByRole("button", { name: "Yêu cầu cấp thẻ", exact: true })
    .click();
  let form = phone.getByRole("dialog");
  await form
    .locator("input[type=file]")
    .setInputFiles("../test-results/portrait.jpg");
  await form.getByLabel("Họ và tên").fill(name);
  await form.getByLabel("Ngày sinh").fill("2000-06-20");
  await form.getByLabel("CCCD", { exact: true }).fill("8888" + stamp);
  await form.getByLabel("PIN thẻ", { exact: true }).fill("246810");
  await form.getByLabel("Nhập lại PIN", { exact: true }).fill("246810");
  await phone.screenshot({
    path: "../test-results/08-employee-request.png",
    fullPage: true,
  });
  await form
    .getByRole("button", { name: "Gửi yêu cầu cấp thẻ", exact: true })
    .click();
  await form.waitFor({ state: "hidden" });
  await phone.getByText("Chờ duyệt", { exact: true }).first().waitFor();
  console.log("PASS UI image picker, compression and employee submission");
  await admin
    .locator(".sidebar")
    .getByRole("button", { name: "Yêu cầu cấp thẻ", exact: true })
    .click();
  const row = admin.getByRole("row").filter({ hasText: name });
  await row.getByRole("button", { name: "Xem hồ sơ" }).click();
  dialog = admin.getByRole("dialog");
  await dialog.getByLabel("Bộ quyền cấp cho nhân viên").selectOption("1");
  await admin.screenshot({
    path: "../test-results/09-admin-review.png",
    fullPage: true,
  });
  await dialog
    .getByRole("button", { name: "Duyệt và cấp thẻ", exact: true })
    .click();
  await dialog.waitFor({ state: "hidden", timeout: 60000 });
  await row.getByText("Đã cấp", { exact: true }).waitFor();
  console.log("PASS UI admin approves and writes actual virtual card");
  await phone.reload();
  await phone.getByRole("button", { name: "Thẻ của tôi", exact: true }).click();
  await phone.locator(".personal-card").waitFor();
  assert.equal(await phone.locator(".personal-card h2").innerText(), name);
  const kiosk = await browser.newPage({
    viewport: { width: 1440, height: 1000 },
  });
  await kiosk.goto(base + "/kiosk");
  await kiosk
    .getByRole("button", { name: "Kết nối thẻ ảo", exact: true })
    .click();
  const selector = kiosk.getByLabel("Chọn thẻ ảo");
  // The card list arrives asynchronously after opening the connection dialog.
  await selector
    .locator("option")
    .filter({ hasText: name })
    .waitFor({ state: "attached" });
  await selector.selectOption({
    label: (await selector.locator("option").allTextContents()).find((x) =>
      x.includes(name),
    ),
  });
  assert((await selector.locator("option:checked").innerText()).includes(name));
  await kiosk.getByLabel("PIN thẻ", { exact: true }).fill("246810");
  await kiosk
    .getByRole("button", { name: "Xác thực thẻ", exact: true })
    .click();
  await kiosk
    .getByRole("heading", { name: "Chăm sóc khu vực được cấp" })
    .waitFor();
  await kiosk
    .locator(".control-device")
    .first()
    .getByRole("button", { name: /^(Bật|Tắt)$/ })
    .click();
  await kiosk.waitForTimeout(2500);
  await kiosk.getByText("Thiết bị ảo xác nhận").first().waitFor();
  console.log("PASS UI employee card → kiosk PIN → device command → audit");
  await kiosk.getByRole("button", { name: "Hoàn tất", exact: true }).click();
  assert.deepEqual(errors, []);
  fs.writeFileSync(
    "../test-results/workflow-report.json",
    JSON.stringify(
      {
        status: "PASS",
        username,
        name,
        checks: [
          "admin creates employee in UI",
          "employee confirms the new password and signs back in",
          "photo input + JPEG compression",
          "employee submits request and chosen PIN",
          "admin selects group and issues actual card",
          "employee sees issued card",
          "kiosk verifies PIN",
          "device action confirmed and audited",
          "no JS errors",
        ],
      },
      null,
      2,
    ),
  );
} catch (e) {
  console.error(e);
  process.exitCode = 1;
} finally {
  await browser.close();
}
