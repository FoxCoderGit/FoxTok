import { createHash, createPublicKey, verify, sign } from "node:crypto";

export const MAX_ENVELOPE = 64 * 1024;
export const RULE_IDS = ["screen-awake", "immersive"];
export const sha256 = (bytes) =>
  createHash("sha256").update(bytes).digest("hex");
export class Problem extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}
export function requireValue(condition, message, status = 400) {
  if (!condition) throw new Problem(status, message);
}
const integer = (n) => Number.isSafeInteger(n) && n >= 0;
const hex = (s) => typeof s === "string" && /^[a-f0-9]{64}$/.test(s);
export function validateManifest(m, now = Math.floor(Date.now() / 1000)) {
  requireValue(m && m.schema === 1, "Неподдерживаемая схема");
  requireValue(["rules", "engine"].includes(m.kind), "Неизвестный тип релиза");
  requireValue(
    typeof m.id === "string" && /^[a-z0-9][a-z0-9._-]{0,79}$/.test(m.id),
    "Некорректный ID",
  );
  requireValue(
    integer(m.sequence) && m.sequence > 0,
    "Некорректная последовательность",
  );
  requireValue(["stable", "beta"].includes(m.channel), "Неизвестный канал");
  requireValue(
    integer(m.issuedAt) &&
      m.issuedAt <= now + 300 &&
      integer(m.expiresAt) &&
      m.expiresAt > now &&
      m.expiresAt > m.issuedAt,
    "Релиз ещё не действует или истёк",
  );
  requireValue(
    integer(m.engineMin) &&
      integer(m.engineMax) &&
      m.engineMin > 0 &&
      m.engineMin <= m.engineMax,
    "Некорректная совместимость движка",
  );
  requireValue(
    m.core?.packageName === "com.zhiliaoapp.musically" &&
      integer(m.core.versionCode) &&
      m.core.versionCode > 0 &&
      hex(m.core.sha256),
    "Необходимо зафиксировать ядро TikTok",
  );
  requireValue(
    typeof m.notes === "string" && m.notes.length <= 4000,
    "Некорректное описание",
  );
  if (m.kind === "rules") {
    requireValue(
      Array.isArray(m.rules) && m.rules.length <= RULE_IDS.length,
      "Некорректные правила",
    );
    const ids = new Set();
    for (const r of m.rules) {
      requireValue(
        r &&
          RULE_IDS.includes(r.id) &&
          typeof r.enabled === "boolean" &&
          !ids.has(r.id) &&
          Object.keys(r).every((k) => ["id", "enabled"].includes(k)),
        "Неизвестное или повторное правило",
      );
      ids.add(r.id);
    }
  } else {
    requireValue(
      integer(m.engineVersion) &&
        m.engineVersion > 0 &&
        m.artifact?.name === "foxtok-engine.apk" &&
        integer(m.artifact.size) &&
        m.artifact.size > 0 &&
        m.artifact.size <= 64 * 1024 * 1024 &&
        hex(m.artifact.sha256) &&
        hex(m.artifact.certificateSha256),
      "Некорректный APK движка",
    );
  }
  return m;
}
function verifyPayload(envelope, trustedKeys) {
  requireValue(
    envelope &&
      Object.keys(envelope).sort().join(",") === "keyId,payload,signature",
    "Некорректный конверт",
  );
  requireValue(
    typeof envelope.keyId === "string" &&
      Object.hasOwn(trustedKeys, envelope.keyId),
    "Неизвестный ключ подписи",
  );
  for (const k of ["payload", "signature"])
    requireValue(
      typeof envelope[k] === "string" &&
        envelope[k].length > 0 &&
        /^[A-Za-z0-9+/]*={0,2}$/.test(envelope[k]),
      "Некорректный base64",
    );
  const bytes = Buffer.from(envelope.payload, "base64");
  requireValue(
    bytes.length <= MAX_ENVELOPE &&
      bytes.toString("base64") === envelope.payload,
    "Превышен размер пакета или base64 неканоничен",
  );
  let valid = false;
  try {
    valid = verify(
      "sha256",
      bytes,
      createPublicKey(trustedKeys[envelope.keyId]),
      Buffer.from(envelope.signature, "base64"),
    );
  } catch {}
  requireValue(valid, "Подпись недействительна");
  let manifest;
  try {
    manifest = JSON.parse(
      new TextDecoder("utf-8", { fatal: true }).decode(bytes),
    );
  } catch {
    throw new Problem(400, "Некорректный JSON");
  }
  return manifest;
}
export function readEnvelope(envelope, trustedKeys, now) {
  return validateManifest(verifyPayload(envelope, trustedKeys), now);
}
// Local release tooling compares a new release with the immutable APK baseline.
// A past distribution deadline does not invalidate that version comparison.
export function bundledEngineIdentity(envelope, trustedKeys) {
  const m = verifyPayload(envelope, trustedKeys);
  validateManifest(m, Math.min(Math.floor(Date.now() / 1000), m?.issuedAt));
  requireValue(
    m.kind === "engine" && m.channel === "stable" &&
      m.engineMin === 2 && m.engineMax === 2 &&
      m.id === `engine-${m.engineVersion}-api2-bundle-${m.sequence}`,
    "Ожидалось описание встроенного движка",
  );
  return {
    core: m.core, sequence: m.sequence, engineVersion: m.engineVersion,
    certificateSha256: m.artifact.certificateSha256,
  };
}
export function seal(manifest, privateKey, keyId) {
  validateManifest(manifest);
  const bytes = Buffer.from(JSON.stringify(manifest));
  return {
    keyId,
    payload: bytes.toString("base64"),
    signature: sign("sha256", bytes, privateKey).toString("base64"),
  };
}
export function compatible(m, { engine, coreVersion, coreSha256, channel }) {
  return (
    m.engineMin <= engine &&
    engine <= m.engineMax &&
    m.core.versionCode === coreVersion &&
    m.core.sha256 === coreSha256 &&
    m.channel === channel
  );
}
