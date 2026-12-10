import assert from "node:assert/strict";
import { chromium } from "@playwright/test";
import { createServer } from "vite";

const server = await createServer({ server: { host: "127.0.0.1", port: 4175, strictPort: true } });
let browser;
try {
  await server.listen();
  browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH || "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
    headless: true,
  });
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route("**/api/**", async (route) => {
    const path = new URL(route.request().url()).pathname;
    const value = path === "/api/auth/login"
      ? { token: "ui-test-token", role: "ADMIN", name: "Admin" }
      : path === "/api/admin/overview"
        ? { users: 1, pending: 0, cards: 0, online: 0, areas: 3, logs: [] }
        : [];
    await route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(value) });
  });
  await page.goto("http://127.0.0.1:4175/admin");
  await page.getByRole("heading", { name: "Chào mừng trở lại" }).waitFor();
  await page.screenshot({ path: "../docs/images/cloud-admin-login.png", fullPage: true });
  await page.locator('input[name="username"]').fill("admin");
  await page.locator('input[name="password"]').fill("ui-test-only");
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.getByRole("button", { name: "Nhân viên" }).waitFor();
  await page.getByRole("button", { name: "Yêu cầu cấp thẻ" }).click();
  assert.equal(page.url().endsWith("/admin"), true);
  assert.deepEqual(errors, []);
  console.log("PASS: admin login and requests UI (mocked API)");
} finally {
  await browser?.close();
  await server.close();
}
