// Create a Stable envelope for the exact signed Beta APK that was tested.
// This command never connects to the production service.
import { createHash } from "node:crypto";
import { closeSync, openSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { pathToFileURL } from "node:url";
import { bundledEngineIdentity, readEnvelope, seal } from "../server/src/protocol.mjs";

export function promote({ beta, factory, apk, sequence, keys, privateKey, keyId, expectedId }) {
  const source = readEnvelope(beta, keys);
  const baseline = bundledEngineIdentity(factory, keys);
  if (source.kind !== "engine" || source.channel !== "beta" ||
      (expectedId !== undefined && source.id !== expectedId) ||
      source.id !== `beta-engine-${source.engineVersion}-api2-${source.sequence}` ||
      source.engineVersion <= baseline.engineVersion || source.sequence <= baseline.sequence ||
      source.engineMin !== 2 || source.engineMax !== 2 ||
      source.artifact.certificateSha256 !== baseline.certificateSha256 ||
      ["packageName", "versionCode", "sha256"].some(key => source.core[key] !== baseline.core[key]))
    throw new Error("Expected a compatible Beta update for the installed core and signer");
  if (!Number.isSafeInteger(sequence) || sequence <= baseline.sequence)
    throw new Error("Stable sequence must exceed the bundled sequence");
  if (source.artifact.size !== apk.length ||
      createHash("sha256").update(apk).digest("hex") !== source.artifact.sha256)
    throw new Error("Beta APK differs from the signed release");
  const issuedAt = Math.floor(Date.now() / 1000);
  const manifest = {
    ...source,
    id: `stable-engine-${source.engineVersion}-api2-${sequence}`,
    channel: "stable", sequence, issuedAt, expiresAt: issuedAt + 90 * 86400,
    notes: `Promoted from verified Beta ${source.id}`,
  };
  const envelope = seal(manifest, privateKey, keyId);
  readEnvelope(envelope, keys);
  return { manifest, envelope };
}

// The signed envelope is the last file made available for import. Only roll
// back files exclusively created by this invocation on a collision or I/O error.
export function savePromotion(directory, { manifest, envelope }, apk) {
  if (!/^stable-engine-\d+-api2-\d+$/.test(manifest.id)) throw new Error("Invalid Stable ID");
  const base = resolve(directory, manifest.id);
  const created = [];
  try {
    for (const [suffix, contents] of [
      [".apk", apk],
      [".manifest.json", JSON.stringify(manifest, null, 2)],
      [".envelope.json", JSON.stringify(envelope, null, 2)],
    ]) {
      const path = base + suffix;
      const fd = openSync(path, "wx");
      created.push(path);
      try { writeFileSync(fd, contents); } finally { closeSync(fd); }
    }
  } catch (error) {
    for (const file of created.reverse()) unlinkSync(file);
    throw error;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const [id, sequence] = process.argv.slice(2);
  if (!/^beta-engine-\d+-api2-\d+$/.test(id))
    throw new Error("Usage: node tools/promote-engine.mjs beta-engine-V-api2-S STABLE_SEQUENCE");
  const read = file => JSON.parse(readFileSync(file, "utf8"));
  const apk = readFileSync(`artifacts/${id}.apk`);
  const { manifest, envelope } = promote({
    beta: read(`artifacts/${id}.envelope.json`),
    factory: read("android/app/src/main/assets/bundled-engine.json"),
    apk, sequence: Number(sequence), expectedId: id,
    keys: read("data/trusted-keys.json"),
    privateKey: readFileSync(process.env.FOXTOK_SIGNING_KEY || "data/release-private.pem", "utf8"),
    keyId: process.env.FOXTOK_KEY_ID || "foxtok-release-1",
  });
  savePromotion("artifacts", { manifest, envelope }, apk);
  console.log("Local Stable release", manifest.id, manifest.artifact.sha256);
}
