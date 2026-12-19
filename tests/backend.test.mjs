import { test } from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync, randomBytes } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createApp } from "../server/src/app.mjs";
import { seal, readEnvelope, sha256 } from "../server/src/protocol.mjs";

const keys = generateKeyPairSync("ec", {
  namedCurve: "prime256v1",
  privateKeyEncoding: { format: "pem", type: "pkcs8" },
  publicKeyEncoding: { format: "pem", type: "spki" },
});
const trusted = { test: keys.publicKey };
const manifest = (overrides = {}) => ({
  schema: 1,
  id: "rules-1",
  sequence: 1,
  kind: "rules",
  channel: "stable",
  issuedAt: Math.floor(Date.now() / 1000) - 10,
  expiresAt: Math.floor(Date.now() / 1000) + 3600,
  engineMin: 1,
  engineMax: 1,
  core: {
    packageName: "com.zhiliaoapp.musically",
    versionCode: 100,
    sha256: "a".repeat(64),
  },
  notes: "Verified update",
  rules: [{ id: "screen-awake", enabled: true }],
  ...overrides,
});
async function fixture(t) {
  const dir = mkdtempSync(join(tmpdir(), "foxtok-test-"));
  const app = createApp({
    dataDir: dir,
    trustedKeys: trusted,
    adminPassword: "a-strong-test-password",
    origin: "http://127.0.0.1",
    host: "127.0.0.1",
  });
  await new Promise((r) => app.server.listen(0, "127.0.0.1", r));
  const base = `http://127.0.0.1:${app.server.address().port}`;
  t.after(async () => {
    await new Promise((r) => app.server.close(r));
    rmSync(dir, { recursive: true, force: true });
  });
  let cookie = "",
    csrf = "";
  async function request(path, method = "GET", data, custom = {}) {
    const res = await fetch(base + path, {
      method,
      headers: {
        Origin: "http://127.0.0.1",
        Cookie: cookie,
        "X-CSRF-Token": csrf,
        ...(data ? { "Content-Type": "application/json" } : {}),
        ...custom,
      },
      body: data ? JSON.stringify(data) : undefined,
    });
    return {
      status: res.status,
      data: await res.json(),
      cookie: res.headers.get("set-cookie"),
    };
  }
  async function login() {
    const r = await request("/api/login", "POST", {
      password: "a-strong-test-password",
    });
    assert.equal(r.status, 200);
    cookie = r.cookie.split(";")[0];
    csrf = r.data.csrf;
  }
  async function upload(id, bytes) {
    const r = await fetch(base + `/api/admin/releases/${id}/artifact`, {
      method: "PUT",
      headers: {
        Origin: "http://127.0.0.1",
        Cookie: cookie,
        "X-CSRF-Token": csrf,
        "Content-Type": "application/vnd.android.package-archive",
      },
      body: bytes,
    });
    return { status: r.status, data: await r.json() };
  }
  return { ...app, request, login, base, upload };
}

test("usage requires separate consent, retries are idempotent, channel metrics and erasure cascade", async (t) => {
  const a = await fixture(t);
  await a.login();
  const day = (offset) => new Date(Date.now() - offset * 86400000).toISOString().slice(0, 10);
  const b = { consent: true, id: "c".repeat(32), token: "d".repeat(64), engine: 5,
    core: 2023803030, android: 36, rules: "rules-1", channel: "stable", status: "healthy" };
  assert.equal((await a.request("/v1/telemetry", "POST", { ...b, foreground: true })).status, 400);
  assert.equal((await a.request("/v1/telemetry", "POST", b)).status, 202);
  let overview = (await a.request("/api/admin/overview")).data;
  assert.equal(overview.metrics.online, 0);
  assert.equal(overview.metrics.usageMs, 0);
  assert.equal(overview.metrics.dau, 0, "Legacy update checks do not prove foreground activity");
  const v2 = { ...b, consentVersion: 2, foreground: true,
    usageDays: [{ day: day(0), totalMs: 60000 }, { day: day(3), totalMs: 120000 }] };
  assert.equal((await a.request("/v1/telemetry", "POST", v2)).status, 202);
  assert.equal((await a.request("/v1/telemetry", "POST", v2)).status, 202);
  assert.equal((await a.request("/v1/telemetry", "POST", { ...v2, usageDays: [{ day: day(0), totalMs: 1 }] })).status, 202);
  overview = (await a.request("/api/admin/overview")).data;
  assert.equal(overview.metrics.online, 1);
  assert.equal(overview.metrics.usageMs, 180000);
  assert.equal(overview.metrics.dau, 1);
  assert.equal(overview.metrics.wau, 1);
  assert.equal(overview.metrics.mau, 1);
  assert.equal(overview.series.length, 7);
  assert.equal(overview.series.find((r) => r.day === day(3)).active, 1);
  assert.equal(overview.series.find((r) => r.day === day(3)).usageMs, 120000);
  assert.equal(overview.versions[0].installs, 1);
  assert.equal((await a.request("/api/admin/overview?channel=beta")).data.metrics.usageMs, 0);
  const invalid = [
    { ...v2, consentVersion: 1 }, { ...v2, foreground: "true" },
    { ...v2, usageDays: [{ day: day(0), totalMs: 86400001 }] },
    { ...v2, usageDays: [{ day: day(0), totalMs: -1 }] },
    { ...v2, usageDays: [{ day: day(-1), totalMs: 10 }] },
    { ...v2, usageDays: [{ day: day(90), totalMs: 10 }] },
    { ...v2, usageDays: [{ day: "2026-02-30", totalMs: 10 }] },
    { ...v2, usageDays: [v2.usageDays[0], v2.usageDays[0]] },
    { ...v2, usageDays: [{ ...v2.usageDays[0], url: "sensitive" }] },
    { ...v2, account: "sensitive" },
  ];
  for (const payload of invalid)
    assert.equal((await a.request("/v1/telemetry", "POST", payload)).status, 400);
  assert.equal((await a.request("/v1/telemetry", "POST", { ...v2, token: "e".repeat(64) })).status, 403);
  await a.request("/v1/telemetry", "POST", { ...v2, foreground: false });
  assert.equal((await a.request("/api/admin/overview")).data.metrics.online, 0);
  const lastActive = a.store.db.prepare("SELECT lastActive FROM presence WHERE installId=?").get(b.id).lastActive;
  await a.request("/v1/telemetry", "POST", { ...v2, foreground: false });
  assert.equal(a.store.db.prepare("SELECT lastActive FROM presence WHERE installId=?").get(b.id).lastActive, lastActive);
  await a.request("/v1/telemetry", "POST", v2);
  a.store.db.prepare("UPDATE presence SET updatedAt=?").run(Date.now() - 121000);
  assert.equal((await a.request("/api/admin/overview")).data.metrics.online, 0);
  assert.equal((await a.request("/v1/telemetry", "DELETE", { id: b.id, token: b.token })).status, 200);
  for (const table of ["installs", "events", "presence", "usage_days", "telemetry_consent"])
    assert.equal(a.store.db.prepare(`SELECT COUNT(*) n FROM ${table}`).get().n, 0);
});

test("server errors keep only type/group aggregates and expire", async (t) => {
  const a = await fixture(t);
  a.store.serverError(new TypeError("secret-user-token"), "admin");
  a.store.serverError(new TypeError("secret-account-url"), "admin");
  a.store.serverError({ name: "sensitive", message: "private" }, "/private/account");
  const rows = a.store.db.prepare("SELECT * FROM server_errors").all();
  assert.equal(rows.length, 2);
  assert.equal(rows.find((r) => r.code === "TypeError").count, 2);
  assert.equal(rows.find((r) => r.code === "Error").route, "other");
  assert.doesNotMatch(JSON.stringify(rows), /secret|private|sensitive/);
  a.store.db.prepare("UPDATE server_errors SET lastSeen=?").run(Date.now() - 31 * 86400000);
  a.store.prune();
  assert.equal(a.store.db.prepare("SELECT COUNT(*) n FROM server_errors").get().n, 0);
});
test("signature rejects tampering, unknown keys, expired and executable rule payloads", () => {
  const e = seal(manifest(), keys.privateKey, "test");
  assert.equal(readEnvelope(e, trusted).id, "rules-1");
  assert.throws(
    () =>
      readEnvelope(
        {
          ...e,
          payload: Buffer.from(
            JSON.stringify(manifest({ notes: "modified" })),
          ).toString("base64"),
        },
        trusted,
      ),
    /Подпись/,
  );
  assert.throws(
    () => readEnvelope({ ...e, keyId: "attacker" }, trusted),
    /ключ/,
  );
  assert.throws(
    () => readEnvelope(e, trusted, Math.floor(Date.now() / 1000) + 7200),
    /истёк/,
  );
  assert.throws(
    () =>
      seal(
        manifest({ rules: [{ id: "execute-code", enabled: true }] }),
        keys.privateKey,
        "test",
      ),
    /правило/,
  );
  assert.throws(
    () =>
      seal(
        manifest({
          rules: [{ id: "immersive", enabled: true, script: "evil" }],
        }),
        keys.privateKey,
        "test",
      ),
    /правило/,
  );
});
test("authentication, origin, CSRF, secure headers and no secrets in public endpoints", async (t) => {
  const a = await fixture(t);
  assert.equal((await a.request("/api/admin/overview")).status, 401);
  assert.equal(
    (await a.request("/api/login", "POST", { password: "wrong" })).status,
    401,
  );
  await a.login();
  assert.equal(
    (
      await a.request(
        "/api/admin/releases",
        "POST",
        {},
        { "X-CSRF-Token": "wrong" },
      )
    ).status,
    403,
  );
  assert.equal(
    (
      await a.request(
        "/api/admin/releases",
        "POST",
        {},
        { Origin: "https://evil.test" },
      )
    ).status,
    403,
  );
  const health = await fetch(a.base + "/healthz");
  assert.equal(health.headers.get("x-frame-options"), "DENY");
  assert.match(
    health.headers.get("content-security-policy"),
    /frame-ancestors 'none'/,
  );
  assert.equal((await a.request("/data/server.json")).status, 404);
  await a.request("/api/admin/logout", "POST");
  assert.equal((await a.request("/api/admin/session")).status, 401);
});
test("releases are verified, monotonic, compatible, staged and revocable", async (t) => {
  const a = await fixture(t);
  await a.login();
  const e = seal(manifest(), keys.privateKey, "test");
  const query =
    "/v1/updates?engine=1&coreVersion=100&coreSha256=" +
    "a".repeat(64) +
    "&cohort=" +
    "b".repeat(32) +
    "&channel=stable";
  assert.equal((await a.request("/api/admin/releases", "POST", e)).status, 201);
  assert.equal((await a.request(query)).data.rules, null);
  assert.equal((await a.request("/api/admin/releases", "POST", e)).status, 409);
  assert.equal(
    (
      await a.request("/api/admin/releases/rules-1/publish", "POST", {
        rollout: 100,
      })
    ).status,
    200,
  );
  assert.deepEqual((await a.request(query)).data.rules, e);
  assert.equal(
    (await a.request(query.replace("engine=1", "engine=2"))).data.rules,
    null,
  );
  assert.equal(
    (await a.request(query.replace("coreVersion=100", "coreVersion=101"))).data
      .rules,
    null,
  );
  assert.equal(
    (await a.request(query.replace("channel=stable", "channel=beta"))).data
      .rules,
    null,
  );
  assert.equal(
    (await a.request("/api/admin/releases/rules-1/revoke", "POST", {})).status,
    200,
  );
  assert.equal((await a.request(query)).data.rules, null);
  assert.equal(
    (
      await a.request("/api/admin/releases/rules-1/publish", "POST", {
        rollout: 100,
      })
    ).status,
    409,
  );
  assert.equal((await a.request("/api/admin/overview")).data.audit.length, 3);
});
test("engine publication requires exact signed APK hash and size", async (t) => {
  const a = await fixture(t);
  await a.login();
  const bytes = Buffer.from("test artifact");
  const m = manifest({
    kind: "engine",
    id: "engine-1",
    engineVersion: 1,
    artifact: {
      name: "foxtok-engine.apk",
      size: bytes.length,
      sha256: sha256(bytes),
      certificateSha256: "b".repeat(64),
    },
  });
  delete m.rules;
  a.store.addRelease(seal(m, keys.privateKey, "test"));
  assert.equal(
    (
      await a.request("/api/admin/releases/engine-1/publish", "POST", {
        rollout: 100,
      })
    ).status,
    409,
  );
  // Missing and revoked executable artifacts never become public downloads.
  assert.equal(
    (await a.request("/v1/artifacts/" + sha256(bytes) + ".apk")).status,
    404,
  );
  assert.equal(
    (await a.upload("engine-1", Buffer.from("wrong bytes"))).status,
    400,
  );
  assert.equal((await a.upload("engine-1", bytes)).status, 200);
  assert.equal(
    (
      await a.request("/api/admin/releases/engine-1/publish", "POST", {
        rollout: 100,
      })
    ).status,
    200,
  );
  const download = await fetch(
    a.base + "/v1/artifacts/" + sha256(bytes) + ".apk",
  );
  assert.equal(download.status, 200);
  assert.equal(await download.text(), bytes.toString());
  assert.equal(
    (await a.request("/api/admin/releases/engine-1/revoke", "POST", {})).status,
    200,
  );
  assert.equal(
    (await a.request("/v1/artifacts/" + sha256(bytes) + ".apk")).status,
    404,
  );
});
test("analytics requires consent, authenticates updates/deletion, and erases event history", async (t) => {
  const a = await fixture(t);
  await a.login();
  const event = {
    consent: true,
    id: randomBytes(16).toString("hex"),
    token: randomBytes(32).toString("hex"),
    engine: 1,
    core: 100,
    android: 36,
    rules: "rules-1",
    channel: "stable",
    status: "healthy",
  };
  assert.equal(
    (await a.request("/v1/telemetry", "POST", { ...event, consent: false }))
      .status,
    400,
  );
  assert.equal(
    (
      await a.request("/v1/telemetry", "POST", {
        ...event,
        email: "not allowed",
      })
    ).status,
    400,
  );
  assert.equal((await a.request("/v1/telemetry", "POST", event)).status, 202);
  assert.equal((await a.request("/v1/telemetry", "POST", event)).status, 202);
  assert.equal((await a.request("/api/admin/overview")).data.counts.total, 1);
  assert.equal(a.store.db.prepare("SELECT count(*) n FROM events").get().n, 1);
  assert.equal(
    (
      await a.request("/v1/telemetry", "DELETE", {
        id: event.id,
        token: "0".repeat(64),
      })
    ).status,
    403,
  );
  assert.equal(
    (
      await a.request("/v1/telemetry", "DELETE", {
        id: event.id,
        token: event.token,
      })
    ).status,
    200,
  );
  assert.equal((await a.request("/api/admin/overview")).data.counts.total, 0);
  assert.equal(a.store.db.prepare("SELECT count(*) n FROM events").get().n, 0);
});
test("retention removes stale installs, their history and expired sessions", async (t) => {
  const a = await fixture(t);
  const past = Date.now() - 91 * 86400000;
  a.store.db
    .prepare("INSERT INTO installs VALUES(?,?,?,?,?,?,?,?,?,?)")
    .run("old", "hash", 1, 100, 36, "", "stable", "healthy", past, past);
  a.store.db
    .prepare("INSERT INTO events VALUES(?,?,?)")
    .run("old", "2020-01-01", "healthy");
  a.store.db
    .prepare("INSERT INTO sessions VALUES(?,?,?)")
    .run("old", "old", past);
  a.store.prune();
  assert.equal(
    a.store.db.prepare("SELECT count(*) n FROM installs").get().n,
    0,
  );
  assert.equal(a.store.db.prepare("SELECT count(*) n FROM events").get().n, 0);
  assert.equal(
    a.store.db.prepare("SELECT count(*) n FROM sessions").get().n,
    0,
  );
});
