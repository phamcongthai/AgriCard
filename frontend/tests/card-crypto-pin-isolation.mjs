// Run against a freshly seeded test stack. Both runs provision a disposable employee card.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const base = process.env.AGRI_BASE_URL || "http://127.0.0.1:8181";
const db = process.env.AGRI_TEST_DB_CONTAINER || "agricard-db-1";
const script = fileURLToPath(new URL("./card-crypto.mjs", import.meta.url));

function demoSnapshot() {
  // Hash every card/request column, including encrypted PINs, portraits and enrolled keys.
  const rows = execFileSync("docker", [
    "exec", db, "psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-U", "agricard", "-d", "agricard", "-c",
    `SELECT u.username, c.serial, c.status, c.crypto_version, r.status,
            md5(row(c.*, r.*)::text)
       FROM cards c JOIN app_users u ON u.id=c.user_id JOIN card_requests r ON r.id=c.request_id
      WHERE u.username ~ '^nv0[1-8]$' ORDER BY u.username, c.id`,
  ], { encoding: "utf8" }).trim().split(/\r?\n/);
  assert.equal(rows.length, 8, "Expected a fresh set of eight seeded demo cards");
  return rows.map((row, i) => {
    const [username, serial, status, version, requestStatus, digest] = row.split("|");
    assert.deepEqual([username, status, version, requestStatus], [`nv0${i + 1}`, "ACTIVE", "2", "ISSUED"]);
    return { username, serial, digest };
  });
}

async function kioskLogin(serial, pin) {
  const cards = await fetch(base + "/api/kiosk/cards");
  assert.equal(cards.status, 200);
  const card = (await cards.json()).find(c => c.serial === serial);
  assert.ok(card, `Expected card ${serial} at this kiosk`);
  const response = await fetch(base + "/api/kiosk/login", {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ cardId: card.id, pin }),
  });
  assert.equal(response.status, 200, `Kiosk login for ${serial}`);
  const session = await response.json();
  assert.equal(session.serial, serial);
  const headers = { Authorization: "Bearer " + session.token };
  const areas = await fetch(base + "/api/kiosk/areas", { headers });
  assert.equal(areas.status, 200);
  assert.ok((await areas.json()).length);
  await fetch(base + "/api/auth/logout", { method: "POST", headers });
}

const before = demoSnapshot();
await kioskLogin(before[0].serial, "123456");
for (const interrupted of [false, true]) {
  const args = interrupted ? [script, "--interrupt-after-pin-change"] : [script];
  const run = spawnSync(process.execPath, args, { encoding: "utf8", timeout: 300000 });
  if (run.error) throw run.error;
  process.stdout.write(run.stdout);
  if (interrupted) {
    assert.equal(run.status, 1, "Expected the intentional interruption");
    const marker = run.stderr.match(/Error: Interrupted after changing the disposable card PIN \((AG-[A-F0-9]+)\)/);
    assert.ok(marker, run.stderr);
    assert.ok(before.every(c => c.serial !== marker[1]));
    await kioskLogin(marker[1], "654321");
  } else {
    assert.equal(run.status, 0, run.stderr);
  }
  await kioskLogin(before[0].serial, "123456");
  assert.deepEqual(demoSnapshot(), before);
  console.log(`PASS ${interrupted ? "interrupted" : "normal"} run: nv01 kiosk login and all eight demo card/request rows preserved`);
}
