import { requireValue } from "./protocol.mjs";

const DAY = 86400000;
const dayAt = (at) => new Date(at).toISOString().slice(0, 10);

// Protocol 1 clients retain their existing, minimal consent. Upgrading the APK does
// not grant permission for presence or usage tracking.
export function validateUsage(b, now = Date.now()) {
  const version = b.consentVersion ?? 1;
  requireValue(version === 1 || version === 2, "Неизвестная версия согласия");
  const common = ["consent", "consentVersion", "id", "token", "engine", "core",
    "android", "rules", "channel", "status"];
  const allowed = version === 2 ? [...common, "foreground", "usageDays"] : common;
  requireValue(Object.keys(b).every((k) => allowed.includes(k)), "Лишние поля аналитики");
  if (version === 1) return { version, days: [] };
  requireValue(typeof b.foreground === "boolean", "Нужно состояние приложения");
  requireValue(Array.isArray(b.usageDays) && b.usageDays.length <= 90, "Некорректное время использования");
  const seen = new Set();
  const firstDay = dayAt(now - 89 * DAY), lastDay = dayAt(now);
  for (const row of b.usageDays) {
    requireValue(row && typeof row === "object" && !Array.isArray(row) &&
      Object.keys(row).length === 2 && Object.hasOwn(row, "day") && Object.hasOwn(row, "totalMs"),
    "Некорректный день использования");
    requireValue(typeof row.day === "string" && /^\d{4}-\d{2}-\d{2}$/.test(row.day) &&
      Number.isFinite(Date.parse(row.day)) && dayAt(Date.parse(row.day)) === row.day &&
      row.day >= firstDay && row.day <= lastDay && !seen.has(row.day), "Некорректная дата использования");
    requireValue(Number.isSafeInteger(row.totalMs) && row.totalMs >= 0 && row.totalMs <= DAY,
      "Некорректная длительность");
    seen.add(row.day);
  }
  return { version, foreground: b.foreground, days: b.usageDays };
}

// Called inside the installation transaction. Cumulative day totals make retries
// and offline uploads idempotent; a delayed request cannot reduce a stored total.
export function saveUsage(store, id, usage, now) {
  store.db.prepare(`INSERT INTO telemetry_consent VALUES(?,?,?)
    ON CONFLICT(installId) DO UPDATE SET version=MAX(version,excluded.version),
    grantedAt=CASE WHEN version<excluded.version THEN excluded.grantedAt ELSE grantedAt END`)
    .run(id, usage.version, now);
  if (usage.version !== 2) return;
  store.db.prepare(`INSERT INTO presence VALUES(?,?,?,?) ON CONFLICT(installId)
    DO UPDATE SET foreground=excluded.foreground,updatedAt=excluded.updatedAt,
    lastActive=CASE WHEN excluded.foreground=1 OR foreground=1 THEN excluded.updatedAt ELSE lastActive END`)
    .run(id, Number(usage.foreground), now, usage.foreground ? now : 0);
  const statement = store.db.prepare(`INSERT INTO usage_days VALUES(?,?,?)
    ON CONFLICT(installId,day) DO UPDATE SET totalMs=MAX(totalMs,excluded.totalMs)`);
  for (const row of usage.days) statement.run(id, row.day, row.totalMs);
}

export function usageOverview(store, channel, days, now = Date.now()) {
  const filter = channel === "all" ? "" : " AND i.channel=?";
  const params = channel === "all" ? [] : [channel];
  const active = `WITH activity AS (
    SELECT installId,day FROM events WHERE status='active' UNION
    SELECT installId,day FROM usage_days WHERE totalMs>0
  ) SELECT COUNT(DISTINCT a.installId) total FROM activity a
    JOIN installs i ON i.id=a.installId WHERE a.day>=?${filter}`;
  const metrics = {};
  for (const [key, count] of [["dau", 1], ["wau", 7], ["mau", 30]]) {
    metrics[key] = store.db.prepare(active).get(dayAt(now - (count - 1) * DAY), ...params).total;
  }
  metrics.online = store.db.prepare(`SELECT COUNT(*) total FROM presence p JOIN installs i
    ON i.id=p.installId WHERE p.foreground=1 AND p.updatedAt>=?${filter}`)
    .get(now - 120000, ...params).total;
  const cutoff = dayAt(now - (days - 1) * DAY);
  metrics.usageMs = store.db.prepare(`SELECT COALESCE(SUM(u.totalMs),0) total
    FROM usage_days u JOIN installs i ON i.id=u.installId WHERE u.day>=?${filter}`)
    .get(cutoff, ...params).total;
  const usage = store.db.prepare(`SELECT u.day,SUM(u.totalMs) usageMs FROM usage_days u
    JOIN installs i ON i.id=u.installId WHERE u.day>=?${filter} GROUP BY u.day ORDER BY u.day`)
    .all(cutoff, ...params);
  const versions = store.db.prepare(`SELECT i.engine,i.core,COUNT(*) installs FROM installs i
    WHERE i.lastSeen>=?${filter} GROUP BY i.engine,i.core ORDER BY installs DESC`)
    .all(now - days * DAY, ...params);
  const reported = store.db.prepare(`WITH activity AS (
    SELECT installId,day,1 activeFlag,0 rollback FROM events WHERE status='active' UNION ALL
    SELECT installId,day,1 activeFlag,0 rollback FROM usage_days WHERE totalMs>0 UNION ALL
    SELECT installId,day,0 activeFlag,1 rollback FROM events WHERE status='rollback'
  ) SELECT a.day,COUNT(DISTINCT CASE WHEN a.activeFlag THEN a.installId END) active,
    COUNT(DISTINCT CASE WHEN a.rollback THEN a.installId END) rollbacks
    FROM activity a JOIN installs i ON i.id=a.installId WHERE a.day>=?${filter}
    GROUP BY a.day ORDER BY a.day`).all(cutoff, ...params);
  const byDay = new Map(reported.map((r) => [r.day, r]));
  const usageByDay = new Map(usage.map((r) => [r.day, r.usageMs]));
  const series = Array.from({ length: days }, (_, n) => {
    const day = dayAt(now - (days - 1 - n) * DAY);
    return { day, active: 0, rollbacks: 0, ...byDay.get(day), usageMs: usageByDay.get(day) || 0 };
  });
  return { metrics, usage, versions, series, timezone: "UTC", onlineWindowSeconds: 120 };
}
