import http from "node:http";
import https from "node:https";
import {
  readFileSync,
  existsSync,
  mkdirSync,
  createReadStream,
  renameSync,
  rmSync,
  statSync,
  statfsSync,
  openSync,
  writeSync,
  closeSync,
  fsyncSync,
} from "node:fs";
import { resolve, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { randomBytes, timingSafeEqual, createHash } from "node:crypto";
import { totalmem, freemem, loadavg, uptime } from "node:os";
import { Store, hashToken, passwordHash, passwordMatches } from "./store.mjs";
import { MAX_ENVELOPE, requireValue, Problem, sha256 } from "./protocol.mjs";
import { validateUsage, saveUsage, usageOverview } from "./telemetry.mjs";

const publicDir = resolve(dirname(fileURLToPath(import.meta.url)), "../public");
const token = () => randomBytes(32).toString("base64url");
const safeEqual = (a, b) =>
  typeof a === "string" &&
  typeof b === "string" &&
  a.length === b.length &&
  timingSafeEqual(Buffer.from(a), Buffer.from(b));
const mime = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".svg": "image/svg+xml",
};
async function body(req, limit) {
  const chunks = [];
  let size = 0;
  for await (const chunk of req) {
    size += chunk.length;
    requireValue(size <= limit, "Превышен размер запроса", 413);
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}
async function jsonBody(req, limit = MAX_ENVELOPE * 2) {
  requireValue(
    req.headers["content-type"]?.split(";")[0] === "application/json",
    "Требуется application/json",
    415,
  );
  try {
    const value = JSON.parse((await body(req, limit)).toString("utf8"));
    requireValue(value && typeof value === "object" && !Array.isArray(value), "Требуется объект JSON");
    return value;
  } catch (e) {
    if (e instanceof Problem) throw e;
    throw new Problem(400, "Некорректный JSON");
  }
}
export function createApp(config) {
  mkdirSync(config.dataDir, { recursive: true });
  const artifactDir = join(config.dataDir, "artifacts");
  mkdirSync(artifactDir, { recursive: true });
  const store = new Store(
    join(config.dataDir, "foxtok.sqlite"),
    config.trustedKeys,
  );
  if (
    config.adminPassword &&
    !store.db.prepare("SELECT name FROM users LIMIT 1").get()
  ) {
    store.db
      .prepare("INSERT INTO users VALUES(?,?)")
      .run("admin", passwordHash(config.adminPassword));
  }
  const limits = new Map();
  function rate(req, key, max, windowMs) {
    const id = `${key}:${req.socket.remoteAddress}`;
    const now = Date.now();
    let entry = limits.get(id);
    if (!entry || entry.until < now) {
      entry = { until: now + windowMs, count: 0 };
      limits.set(id, entry);
    }
    requireValue(
      ++entry.count <= max,
      "Слишком много запросов. Повторите позже.",
      429,
    );
  }
  const prune = setInterval(() => {
    store.prune();
    const now = Date.now();
    for (const [k, v] of limits) if (v.until < now) limits.delete(k);
  }, 60000);
  prune.unref();
  function auth(req, mutation = false) {
    const cookies = Object.fromEntries(
      (req.headers.cookie || "").split(";").map((s) => s.trim().split("=")),
    );
    const session = store.db
      .prepare("SELECT * FROM sessions WHERE hash=? AND expires>?")
      .get(hashToken(cookies.foxtok || ""), Date.now());
    requireValue(session, "Войдите в панель", 401);
    if (mutation) {
      requireValue(
        safeEqual(req.headers["x-csrf-token"], session.csrf),
        "Проверка CSRF не пройдена",
        403,
      );
      requireValue(
        req.headers.origin === config.origin,
        "Недопустимый Origin",
        403,
      );
    }
    return session;
  }
  const artifactPath = (m) => join(artifactDir, m.artifact.sha256 + ".apk");
  const artifactExists = (m) =>
    existsSync(artifactPath(m)) &&
    statSync(artifactPath(m)).size === m.artifact.size;
  function send(res, status, data) {
    res.writeHead(status, {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    });
    res.end(JSON.stringify(data));
  }
  async function handler(req, res) {
    let routeGroup = "other";
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("X-Frame-Options", "DENY");
    res.setHeader("Referrer-Policy", "no-referrer");
    res.setHeader(
      "Permissions-Policy",
      "camera=(), microphone=(), geolocation=()",
    );
    res.setHeader(
      "Content-Security-Policy",
      "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
    );
    if (config.tls)
      res.setHeader("Strict-Transport-Security", "max-age=31536000");
    try {
      const url = new URL(req.url, config.origin);
      const p = url.pathname;
      routeGroup = p.startsWith("/api/admin/") ? "admin" : p === "/v1/telemetry" ? "telemetry"
        : p === "/v1/updates" ? "updates" : p.startsWith("/v1/artifacts/") ? "artifact"
          : ["/", "/app.js", "/styles.css", "/fox.svg"].includes(p) ? "static" : "other";
      if (req.method === "GET" && p === "/healthz")
        return send(res, 200, {
          status: "ok",
          service: "foxtok",
          version: "0.1.0",
        });
      if (req.method === "POST" && p === "/api/login") {
        requireValue(
          req.headers.origin === config.origin,
          "Недопустимый Origin",
          403,
        );
        rate(req, "login", 8, 15 * 60000);
        const b = await jsonBody(req, 4096);
        requireValue(
          typeof b.password === "string" && b.password.length <= 256,
          "Неверные учётные данные",
          401,
        );
        const user = store.db
          .prepare("SELECT * FROM users WHERE name=?")
          .get("admin");
        requireValue(
          user && passwordMatches(b.password, user.password),
          "Неверные учётные данные",
          401,
        );
        const sessionToken = token(),
          csrf = token();
        store.db
          .prepare("INSERT INTO sessions VALUES(?,?,?)")
          .run(hashToken(sessionToken), csrf, Date.now() + 8 * 3600000);
        res.setHeader(
          "Set-Cookie",
          `foxtok=${sessionToken}; HttpOnly; SameSite=Strict; Path=/; Max-Age=28800${config.tls ? "; Secure" : ""}`,
        );
        return send(res, 200, { csrf });
      }
      if (p.startsWith("/api/admin/")) {
        const session = auth(req, req.method !== "GET");
        if (p === "/api/admin/session" && req.method === "GET")
          return send(res, 200, { csrf: session.csrf });
        if (p === "/api/admin/logout" && req.method === "POST") {
          store.db
            .prepare("DELETE FROM sessions WHERE hash=?")
            .run(session.hash);
          res.setHeader(
            "Set-Cookie",
            `foxtok=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0${config.tls ? "; Secure" : ""}`,
          );
          return send(res, 200, { ok: true });
        }
        if (p === "/api/admin/releases" && req.method === "GET")
          return send(res, 200, store.releases());
        if (p === "/api/admin/releases" && req.method === "POST")
          return send(res, 201, store.addRelease(await jsonBody(req)));
        const action = p.match(
          /^\/api\/admin\/releases\/([a-z0-9._-]+)\/(publish|revoke)$/,
        );
        if (action && req.method === "POST") {
          const b = await jsonBody(req);
          store.transition(action[1], action[2], b.rollout, artifactExists);
          return send(res, 200, { ok: true });
        }
        const artifact = p.match(
          /^\/api\/admin\/releases\/([a-z0-9._-]+)\/artifact$/,
        );
        if (artifact && req.method === "PUT") {
          const row = store.db
            .prepare(
              "SELECT manifest FROM releases WHERE id=? AND state='draft' AND kind='engine'",
            )
            .get(artifact[1]);
          requireValue(row, "Черновик движка не найден", 404);
          const m = JSON.parse(row.manifest);
          const tmp = join(artifactDir, token() + ".tmp");
          let fd;
          try {
            fd = openSync(tmp, "wx", 0o600);
            let size = 0;
            const digest = createHash("sha256");
            for await (const chunk of req) {
              size += chunk.length;
              requireValue(size <= m.artifact.size, "Превышен размер APK", 413);
              digest.update(chunk);
              let offset = 0;
              while (offset < chunk.length)
                offset += writeSync(fd, chunk, offset, chunk.length - offset);
            }
            requireValue(
              size === m.artifact.size &&
                digest.digest("hex") === m.artifact.sha256,
              "Размер или SHA-256 APK не совпадает",
            );
            fsyncSync(fd);
            closeSync(fd);
            fd = undefined;
            renameSync(tmp, artifactPath(m));
          } finally {
            if (fd !== undefined) closeSync(fd);
            rmSync(tmp, { force: true });
          }
          store.audit("artifact.upload", m.id);
          return send(res, 200, { ok: true });
        }
        if (p === "/api/admin/overview" && req.method === "GET") {
          const days = Number(url.searchParams.get("days") || 7);
          requireValue([7, 30, 90].includes(days), "Неверный период");
          const cutoff = Date.now() - days * 86400000;
          const channel = url.searchParams.get("channel") || "all";
          requireValue(
            ["all", "stable", "beta"].includes(channel),
            "Неверный канал",
          );
          const clause = channel === "all" ? "" : " AND channel=?";
          const args = channel === "all" ? [cutoff] : [cutoff, channel];
          const installs = store.db
            .prepare(
              `SELECT i.id,i.engine,i.core,i.android,i.rules,i.channel,i.status,i.firstSeen,i.lastSeen,
              c.version consentVersion,p.foreground,p.updatedAt presenceAt,p.lastActive,
              COALESCE((SELECT SUM(u.totalMs) FROM usage_days u WHERE u.installId=i.id AND u.day>=?),0) usageMs
              FROM installs i LEFT JOIN telemetry_consent c ON c.installId=i.id LEFT JOIN presence p ON p.installId=i.id
              WHERE i.lastSeen>=?${clause} ORDER BY i.lastSeen DESC LIMIT 500`,
            )
            .all(new Date(Date.now() - (days - 1) * 86400000).toISOString().slice(0, 10), ...args);
          const counts = store.db
            .prepare(
              `SELECT COUNT(*) total,SUM(status='rollback') rollbacks,COUNT(DISTINCT engine) versions FROM installs WHERE lastSeen>=?${clause}`,
            )
            .get(...args);
          const releases = store.releases();
          return send(res, 200, {
            counts,
            ...usageOverview(store, channel, days),
            installs,
            releases,
            audit: store.db
              .prepare("SELECT * FROM audit ORDER BY id DESC LIMIT 40")
              .all(),
            retentionDays: 90,
            serverErrors: store.db.prepare("SELECT code,route,SUM(count) count,MIN(firstSeen) firstSeen,MAX(lastSeen) lastSeen FROM server_errors GROUP BY code,route ORDER BY lastSeen DESC LIMIT 40").all(),
            generatedAt: Date.now(),
            days,
          });
        }
        if (p === "/api/admin/server" && req.method === "GET") {
          const disk = statfsSync(config.dataDir);
          return send(res, 200, {
            status: "ok",
            uptime: process.uptime(),
            hostUptime: uptime(),
            memory: {
              used: totalmem() - freemem(),
              total: totalmem(),
              process: process.memoryUsage().rss,
            },
            disk: {
              free: disk.bavail * disk.bsize,
              total: disk.blocks * disk.bsize,
            },
            load: loadavg(),
            databaseBytes: statSync(join(config.dataDir, "foxtok.sqlite")).size,
            node: process.version,
            now: Date.now(),
          });
        }
        throw new Problem(404, "Метод не найден");
      }
      if (p === "/v1/updates" && req.method === "GET") {
        rate(req, "updates", 180, 60000);
        const client = {
          engine: Number(url.searchParams.get("engine")),
          coreVersion: Number(url.searchParams.get("coreVersion")),
          coreSha256: url.searchParams.get("coreSha256"),
          channel: url.searchParams.get("channel") || "stable",
        };
        requireValue(
          Number.isSafeInteger(client.engine) &&
            client.engine > 0 &&
            Number.isSafeInteger(client.coreVersion) &&
            client.coreVersion > 0 &&
            /^[a-f0-9]{64}$/.test(client.coreSha256) &&
            ["stable", "beta"].includes(client.channel),
          "Некорректные параметры совместимости",
        );
        const seed = url.searchParams.get("cohort");
        requireValue(
          typeof seed === "string" && /^[a-f0-9]{32}$/.test(seed),
          "Некорректная когорта",
        );
        const cohort = parseInt(sha256(seed).slice(0, 8), 16) % 100;
        const rules = store.resolve(client, cohort, "rules");
        const engine = store.resolve(client, cohort, "engine");
        return send(res, 200, {
          rules: rules?.envelope || null,
          engine: engine?.envelope || null,
        });
      }
      const download = p.match(/^\/v1\/artifacts\/([a-f0-9]{64})\.apk$/);
      if (download && req.method === "GET") {
        const r = store.db
          .prepare(
            "SELECT manifest FROM releases WHERE kind='engine' AND state='published'",
          )
          .all()
          .find((r) => {
            const m = JSON.parse(r.manifest);
            return (
              m.artifact.sha256 === download[1] &&
              m.expiresAt * 1000 > Date.now()
            );
          });
        requireValue(r, "Артефакт недоступен", 404);
        const m = JSON.parse(r.manifest);
        requireValue(artifactExists(m), "Артефакт недоступен", 404);
        res.writeHead(200, {
          "Content-Type": "application/vnd.android.package-archive",
          "Content-Length": m.artifact.size,
          "Cache-Control": "private, no-cache",
        });
        return createReadStream(artifactPath(m)).pipe(res);
      }
      if (p === "/v1/telemetry" && req.method === "POST") {
        rate(req, "telemetry", 1200, 60000);
        const b = await jsonBody(req, 16384);
        requireValue(b.consent === true, "Нужно явное согласие");
        const usage = validateUsage(b);
        requireValue(
          /^[a-f0-9]{32}$/.test(b.id) && /^[a-f0-9]{64}$/.test(b.token),
          "Некорректная установка",
        );
        for (const k of ["engine", "core", "android"])
          requireValue(
            Number.isSafeInteger(b[k]) && b[k] > 0 && b[k] < 2147483647,
            "Некорректная версия",
          );
        requireValue(
          typeof b.rules === "string" &&
            /^[a-z0-9._-]{0,80}$/.test(b.rules) &&
            ["stable", "beta"].includes(b.channel) &&
            ["healthy", "rollback", "disabled"].includes(b.status),
          "Некорректное состояние",
        );
        store.transaction(() => {
          const existing = store.db
            .prepare("SELECT token FROM installs WHERE id=?")
            .get(b.id);
          requireValue(
            !existing || safeEqual(existing.token, hashToken(b.token)),
            "Неверный токен установки",
            403,
          );
          rate(req, `telemetry-install:${b.id}`, 30, 60000);
          const now = Date.now();
          store.db
            .prepare(
              "INSERT INTO installs VALUES(?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET engine=excluded.engine,core=excluded.core,android=excluded.android,rules=excluded.rules,channel=excluded.channel,status=excluded.status,lastSeen=excluded.lastSeen",
            )
            .run(
              b.id,
              hashToken(b.token),
              b.engine,
              b.core,
              b.android,
              b.rules,
              b.channel,
              b.status,
              now,
              now,
            );
          store.db
            .prepare("INSERT OR IGNORE INTO events VALUES(?,?,?)")
            .run(b.id, new Date(now).toISOString().slice(0, 10), b.status);
          saveUsage(store, b.id, usage, now);
          if (usage.version === 2 && usage.foreground)
            store.db.prepare("INSERT OR IGNORE INTO events VALUES(?,?,?)")
              .run(b.id, new Date(now).toISOString().slice(0, 10), "active");
        });
        return send(res, 202, { ok: true });
      }
      if (p === "/v1/telemetry" && req.method === "DELETE") {
        rate(req, "forget", 60, 60000);
        const b = await jsonBody(req, 4096);
        requireValue(
          /^[a-f0-9]{32}$/.test(b.id) && /^[a-f0-9]{64}$/.test(b.token),
          "Некорректная установка",
        );
        const row = store.db
          .prepare("SELECT token FROM installs WHERE id=?")
          .get(b.id);
        requireValue(
          !row || safeEqual(row.token, hashToken(b.token)),
          "Неверный токен установки",
          403,
        );
        store.db.prepare("DELETE FROM installs WHERE id=?").run(b.id);
        return send(res, 200, { ok: true });
      }
      if (
        req.method === "GET" &&
        ["/", "/app.js", "/styles.css", "/fox.svg"].includes(p)
      ) {
        const filename = p === "/" ? "index.html" : p.slice(1);
        const ext = "." + filename.split(".").pop();
        res.writeHead(200, {
          "Content-Type": mime[ext],
          "Cache-Control": "no-cache",
        });
        return res.end(readFileSync(join(publicDir, filename)));
      }
      throw new Problem(404, "Не найдено");
    } catch (e) {
      if (res.headersSent) return res.destroy();
      if (!(e instanceof Problem)) {
        // Never log request URLs, bodies, identifiers, tokens, or exception messages.
        console.error("Request failed:", routeGroup);
        try { store.serverError(e, routeGroup); } catch { /* database failure must still return 500 */ }
      }
      send(res, e.status || 500, {
        error: e.status ? e.message : "Внутренняя ошибка сервера",
      });
    }
  }
  const server = config.tls
    ? https.createServer(
        {
          key: readFileSync(config.tls.key),
          cert: readFileSync(config.tls.cert),
          minVersion: "TLSv1.2",
        },
        handler,
      )
    : http.createServer(handler);
  server.requestTimeout = 300000;
  server.headersTimeout = 10000;
  server.maxHeadersCount = 40;
  server.on("close", () => {
    clearInterval(prune);
    store.close();
  });
  return { server, store };
}
