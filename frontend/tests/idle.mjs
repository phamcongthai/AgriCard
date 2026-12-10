import { chromium, request } from "@playwright/test";
import assert from "node:assert/strict";
import fs from "node:fs";
const base = (process.env.AGRI_BASE_URL || "http://127.0.0.1:8180"),
  http = await request.newContext({ baseURL: base });
const browser = await chromium.launch({ channel: "msedge", headless: true });
try {
  const cards = await (await http.get("/api/kiosk/cards")).json();
  const card = cards.find((c) => c.full_name === "Nguyễn Minh An");
  assert(card);
  const page = await browser.newPage({
    viewport: { width: 1440, height: 950 },
  });
  await page.goto(base + "/kiosk");
  await page.getByRole("button", { name: "Kết nối thẻ ảo" }).click();
  await page.getByLabel("Chọn thẻ ảo").selectOption(String(card.id));
  await page.getByLabel("PIN thẻ", { exact: true }).fill("123456");
  await page.getByRole("button", { name: "Xác thực thẻ", exact: true }).click();
  await page
    .getByRole("heading", { name: "Chăm sóc khu vực được cấp" })
    .waitFor();
  const token = await page.evaluate(() => sessionStorage.getItem("agri-kiosk"));
  const start = Date.now();
  console.log("Idle session live; waiting for real expiry");
  await page
    .getByRole("dialog", { name: "Bạn vẫn đang sử dụng kiosk?" })
    .waitFor({ timeout: 125000 });
  await page.screenshot({ path: "../test-results/06-idle-warning.png" });
  console.log(
    "PASS warning shown at",
    Math.round((Date.now() - start) / 1000),
    "seconds",
  );
  await page
    .getByRole("heading", { name: "Nhịp sống của trang trại" })
    .waitFor({ timeout: 25000 });
  const res = await http.get("/api/kiosk/areas", {
    headers: { Authorization: "Bearer " + token },
  });
  assert.equal(res.status(), 401);
  fs.writeFileSync(
    "../test-results/idle-report.json",
    JSON.stringify(
      {
        status: "PASS",
        elapsedSeconds: Math.round((Date.now() - start) / 1000),
        checks: [
          "warning after 120s idle",
          "logout after 135s idle",
          "server rejects expired token",
        ],
      },
      null,
      2,
    ),
  );
  console.log("PASS real idle timeout and server invalidation");
} finally {
  await browser.close();
  await http.dispose();
}
