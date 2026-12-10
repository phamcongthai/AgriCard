import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { setTimeout as delay } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import test from "node:test";

const root = fileURLToPath(new URL("../", import.meta.url));
function compose(...args) {
  return execFileSync("docker", ["compose", ...args], { cwd: root, encoding: "utf8" }).trim();
}
const port = compose("port", "frontend", "80").split(":").at(-1);
const base = "http://127.0.0.1:" + port + "/api";

async function api(path, token, body, status = 200) {
  const response = await fetch(base + path, {
    method: body === undefined ? "GET" : "POST",
    headers: { "Content-Type": "application/json", ...(token && { Authorization: "Bearer " + token }) },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(5000),
  });
  assert.equal(response.status, status, path);
  return response.json();
}

async function until(probe, timeout, message) {
  const limit = Date.now() + timeout;
  do {
    const value = await probe();
    if (value) return value;
    await delay(150);
  } while (Date.now() < limit);
  assert.fail(message);
}

async function connect() {
  const admin = await api("/auth/login", null, { username: "admin", password: "AgriAdmin@2026" });
  const cards = await api("/kiosk/cards");
  const card = cards.find(c => c.full_name === "Nguyễn Minh An");
  assert.ok(card, "Seed nv01 in the local Docker demo first");
  const kiosk = await api("/kiosk/login", null, { cardId: card.id, pin: "123456" });
  return { admin: admin.token, kiosk: kiosk.token };
}

async function timedCycle(t, seconds, expectedOnline, interrupt) {
  let session = await connect();
  const areas = await api("/kiosk/areas", session.kiosk);
  const area = areas.find(a => a.permissions.some(p => p.action === "PUMP"));
  assert.ok(area, "nv01 needs pump permission");
  const pump = area.devices.find(d => d.type === "PUMP");
  assert.ok(pump?.online && !pump.state && !pump.auto_enabled, "Demo pump must start idle and online");
  const command = (body, status) => api("/kiosk/devices/" + pump.id + "/command", session.kiosk, body, status);
  const online = value => api("/admin/devices/" + pump.id + "/simulation", session.admin, { online: value });
  const state = async () => (await api("/public/areas")).find(a => a.id === area.id).devices.find(d => d.id === pump.id);
  const logs = async () => (await api("/kiosk/logs/" + area.id, session.kiosk)).filter(l => l.device_id === pump.id);

  try {
    const sent = await command({ action: "IRRIGATE", duration: seconds });
    assert.equal(sent.status, "SENT");
    const start = await until(async () => (await logs()).find(l => l.id === sent.id && l.status === "SUCCESS"),
      5000, "Irrigation was never acknowledged");
    const running = await state();
    assert.equal(running.state, true);
    await interrupt({ command, online, state, logs, start, reconnect: async () => { session = await connect(); } });
    const interrupted = await state();
    assert.equal(interrupted.state, true, "Pump stopped prematurely");
    assert.equal(interrupted.online, expectedOnline);
    assert.equal(interrupted.irrigation_ends_at, running.irrigation_ends_at, "Original deadline changed");

    const end = await until(async () => (await logs()).find(l =>
      l.id > sent.id && l.action === "IRRIGATION_END" && l.status === "SUCCESS"),
      Math.max(0, Date.parse(start.completed_at) + seconds * 1000 - Date.now()) + 3000,
      "No automatic IRRIGATION_END by the original deadline + 3s");
    const elapsed = Date.parse(end.completed_at) - Date.parse(start.completed_at);
    const overdue = Date.parse(end.completed_at) - Date.parse(running.irrigation_ends_at);
    assert.ok(overdue >= 0 && overdue <= 3000, "End event missed the stored deadline: " + overdue);
    assert.ok(Math.abs(Date.parse(running.irrigation_ends_at) - Date.parse(start.completed_at) - seconds * 1000) <= 250,
      "Deadline does not match requested duration");
    assert.equal(end.user_id, null, "Expected a system event");
    const stopped = await state();
    assert.equal(stopped.state, false);
    assert.equal(stopped.online, expectedOnline);
    assert.equal(stopped.irrigation_ends_at, null);
    await delay(600);
    assert.equal((await logs()).filter(l => l.id > sent.id && l.action === "IRRIGATION_END").length, 1);
    t.diagnostic(`pump=${pump.id} command=${sent.id} duration=${seconds}s elapsed=${elapsed}ms end=${end.id}`);
  } finally {
    const current = await state();
    if (!current.online) await online(true);
    if (current.state) {
      await command({ action: "OFF" });
      await until(async () => !(await state()).state, 5000, "Failed to restore idle pump");
    }
    await api("/auth/logout", session.kiosk, {});
    await api("/auth/logout", session.admin, {});
  }
}

test("offline OFF is rejected and irrigation still ends while offline", async t => {
  await timedCycle(t, 5, false, async ({ online, command, logs, start }) => {
    await online(false);
    await command({ action: "OFF" }, 409);
    assert.ok((await logs()).some(l => l.id > start.id && l.action === "OFF" && l.status === "FAILED"));
  });
});

test("restarting the backend preserves the running pump's original deadline", async t => {
  await timedCycle(t, 25, true, async ({ reconnect }) => {
    compose("restart", "-t", "1", "backend");
    await until(async () => {
      try { return (await api("/health")).status === "UP"; } catch { return false; }
    }, 60000, "Backend failed to restart");
    await reconnect();
  });
});
