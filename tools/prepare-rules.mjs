import { readFileSync, writeFileSync } from "node:fs";
const core = JSON.parse(readFileSync("docs/core-lock.json", "utf8"));
const now = Math.floor(Date.now() / 1000);
const m = {
  schema: 1,
  id: "rules-1",
  sequence: 1,
  kind: "rules",
  channel: "stable",
  issuedAt: now,
  expiresAt: now + 90 * 86400,
  engineMin: 1,
  engineMax: 1,
  core: {
    packageName: core.packageName,
    versionCode: core.versionCode,
    sha256: core.sha256,
  },
  notes:
    "Первые правила FoxTok. Разрешены функции «Не гасить экран» и «Полноэкранный просмотр». Каждая функция включается пользователем отдельно.",
  rules: [
    { id: "screen-awake", enabled: true },
    { id: "immersive", enabled: true },
  ],
};
writeFileSync("artifacts/rules-1.manifest.json", JSON.stringify(m, null, 2), {
  flag: "wx",
});
