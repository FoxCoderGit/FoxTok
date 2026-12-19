import { DatabaseSync } from "node:sqlite";
import {
  randomBytes,
  scryptSync,
  timingSafeEqual,
  createHash,
} from "node:crypto";
import {
  requireValue,
  Problem,
  compatible,
  readEnvelope,
} from "./protocol.mjs";

export const hashToken = (token) =>
  createHash("sha256").update(token).digest("hex");
export function passwordHash(password) {
  const salt = randomBytes(16).toString("hex");
  return `${salt}:${scryptSync(password, salt, 64).toString("hex")}`;
}
export function passwordMatches(password, stored) {
  const [salt, hash] = stored.split(":");
  const value = scryptSync(password, salt, 64);
  return timingSafeEqual(value, Buffer.from(hash, "hex"));
}
export class Store {
  constructor(path, trustedKeys) {
    this.keys = trustedKeys;
    this.db = new DatabaseSync(path);
    this.db
      .exec(`PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;
      CREATE TABLE IF NOT EXISTS users (name TEXT PRIMARY KEY, password TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS sessions (hash TEXT PRIMARY KEY, csrf TEXT NOT NULL, expires INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS releases (id TEXT PRIMARY KEY, sequence INTEGER NOT NULL, kind TEXT NOT NULL, channel TEXT NOT NULL, envelope TEXT NOT NULL, manifest TEXT NOT NULL, state TEXT NOT NULL DEFAULT 'draft', rollout INTEGER NOT NULL DEFAULT 100, created INTEGER NOT NULL, UNIQUE(kind,channel,sequence));
      CREATE TABLE IF NOT EXISTS installs (id TEXT PRIMARY KEY, token TEXT NOT NULL, engine INTEGER NOT NULL, core INTEGER NOT NULL, android INTEGER NOT NULL, rules TEXT NOT NULL, channel TEXT NOT NULL, status TEXT NOT NULL, firstSeen INTEGER NOT NULL, lastSeen INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS events (installId TEXT NOT NULL REFERENCES installs(id) ON DELETE CASCADE, day TEXT NOT NULL, status TEXT NOT NULL, PRIMARY KEY(installId,day,status));
      CREATE TABLE IF NOT EXISTS telemetry_consent (installId TEXT PRIMARY KEY REFERENCES installs(id) ON DELETE CASCADE, version INTEGER NOT NULL, grantedAt INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS presence (installId TEXT PRIMARY KEY REFERENCES installs(id) ON DELETE CASCADE, foreground INTEGER NOT NULL, updatedAt INTEGER NOT NULL, lastActive INTEGER NOT NULL DEFAULT 0);
      CREATE TABLE IF NOT EXISTS usage_days (installId TEXT NOT NULL REFERENCES installs(id) ON DELETE CASCADE, day TEXT NOT NULL, totalMs INTEGER NOT NULL, PRIMARY KEY(installId,day));
      CREATE TABLE IF NOT EXISTS server_errors (day TEXT NOT NULL, code TEXT NOT NULL, route TEXT NOT NULL, count INTEGER NOT NULL, firstSeen INTEGER NOT NULL, lastSeen INTEGER NOT NULL, PRIMARY KEY(day,code,route));
      CREATE TABLE IF NOT EXISTS audit (id INTEGER PRIMARY KEY, at INTEGER NOT NULL, action TEXT NOT NULL, target TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS installs_seen ON installs(lastSeen);
      CREATE INDEX IF NOT EXISTS releases_lookup ON releases(kind,channel,state,sequence);`);
    if (!this.db.prepare("PRAGMA table_info(presence)").all().some((r) => r.name === "lastActive"))
      this.db.exec("ALTER TABLE presence ADD COLUMN lastActive INTEGER NOT NULL DEFAULT 0");
  }
  transaction(fn) {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      const result = fn();
      this.db.exec("COMMIT");
      return result;
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }
  audit(action, target) {
    this.db
      .prepare("INSERT INTO audit(at,action,target) VALUES(?,?,?)")
      .run(Date.now(), action, target);
  }
  serverError(error, group) {
    const code = ["TypeError", "RangeError", "SyntaxError", "ReferenceError"].includes(error.name)
      ? error.name : "Error";
    const route = ["admin", "updates", "telemetry", "artifact", "static"].includes(group) ? group : "other";
    const now = Date.now();
    this.db.prepare(`INSERT INTO server_errors VALUES(?,?,?,1,?,?) ON CONFLICT(day,code,route)
      DO UPDATE SET count=count+1,lastSeen=excluded.lastSeen`).run(new Date(now).toISOString().slice(0, 10), code, route, now, now);
  }
  addRelease(envelope) {
    const m = readEnvelope(envelope, this.keys);
    return this.transaction(() => {
      requireValue(
        !this.db
          .prepare(
            "SELECT id FROM releases WHERE id=? OR (kind=? AND channel=? AND sequence=?)",
          )
          .get(m.id, m.kind, m.channel, m.sequence),
        "Такой ID или номер релиза уже существует",
        409,
      );
      const max =
        this.db
          .prepare(
            "SELECT MAX(sequence) AS value FROM releases WHERE kind=? AND channel=?",
          )
          .get(m.kind, m.channel).value || 0;
      requireValue(m.sequence > max, "Номер релиза должен расти", 409);
      this.db
        .prepare(
          "INSERT INTO releases(id,sequence,kind,channel,envelope,manifest,created) VALUES(?,?,?,?,?,?,?)",
        )
        .run(
          m.id,
          m.sequence,
          m.kind,
          m.channel,
          JSON.stringify(envelope),
          JSON.stringify(m),
          Date.now(),
        );
      this.audit("release.import", m.id);
      return m;
    });
  }
  releases() {
    return this.db
      .prepare(
        "SELECT id,sequence,kind,channel,manifest,state,rollout,created FROM releases ORDER BY created DESC",
      )
      .all()
      .map((r) => ({ ...r, manifest: JSON.parse(r.manifest) }));
  }
  transition(id, action, rollout, artifactExists) {
    return this.transaction(() => {
      const r = this.db.prepare("SELECT * FROM releases WHERE id=?").get(id);
      requireValue(r, "Релиз не найден", 404);
      requireValue(
        ["publish", "revoke"].includes(action),
        "Неизвестное действие",
      );
      if (action === "publish") {
        requireValue(
          r.state === "draft",
          "Опубликовать можно только черновик",
          409,
        );
        const m = readEnvelope(JSON.parse(r.envelope), this.keys);
        requireValue(
          Number.isInteger(rollout) && rollout >= 1 && rollout <= 100,
          "Охват должен быть от 1 до 100%",
        );
        requireValue(
          m.kind !== "engine" || artifactExists(m),
          "Сначала загрузите проверенный APK",
          409,
        );
        this.db
          .prepare("UPDATE releases SET state='published',rollout=? WHERE id=?")
          .run(rollout, id);
      } else {
        requireValue(
          r.state === "published",
          "Отозвать можно только опубликованный релиз",
          409,
        );
        this.db
          .prepare("UPDATE releases SET state='revoked' WHERE id=?")
          .run(id);
      }
      this.audit(`release.${action}`, id);
    });
  }
  resolve(client, cohort, kind) {
    const rows = this.db
      .prepare(
        "SELECT envelope,manifest,rollout FROM releases WHERE kind=? AND channel=? AND state='published' ORDER BY sequence DESC",
      )
      .all(kind, client.channel);
    for (const row of rows) {
      const m = JSON.parse(row.manifest);
      if (
        m.expiresAt * 1000 <= Date.now() ||
        !compatible(m, client) ||
        cohort >= row.rollout
      )
        continue;
      return { envelope: JSON.parse(row.envelope), manifest: m };
    }
    return null;
  }
  prune() {
    this.db.prepare("DELETE FROM sessions WHERE expires<?").run(Date.now());
    const cutoff = Date.now() - 90 * 86400000;
    this.db.prepare("DELETE FROM installs WHERE lastSeen<?").run(cutoff);
    this.db
      .prepare("DELETE FROM events WHERE day<?")
      .run(new Date(cutoff).toISOString().slice(0, 10));
    this.db.prepare("DELETE FROM usage_days WHERE day<?")
      .run(new Date(cutoff).toISOString().slice(0, 10));
    this.db.prepare("DELETE FROM server_errors WHERE lastSeen<?").run(Date.now() - 30 * 86400000);
    this.db
      .prepare("DELETE FROM audit WHERE at<?")
      .run(Date.now() - 365 * 86400000);
  }
  close() {
    this.db.close();
  }
}
