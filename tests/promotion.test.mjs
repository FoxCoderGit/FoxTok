import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash, generateKeyPairSync } from "node:crypto";
import { readEnvelope, seal } from "../server/src/protocol.mjs";
import { promote, savePromotion } from "../tools/promote-engine.mjs";
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { tmpdir } from "node:os";

const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
const keyId = "local-test";
const keys = { [keyId]: publicKey.export({ format: "pem", type: "spki" }) };
const apk = Buffer.from("immutable test fixture");
const issuedAt = Math.floor(Date.now() / 1000);
const source = {
  id: "beta-engine-38-api2-127", kind: "engine", channel: "beta",
  sequence: 127, schema: 1, engineVersion: 38, engineMin: 2, engineMax: 2,
  issuedAt, expiresAt: issuedAt + 3600, notes: "test",
  core: { packageName: "com.zhiliaoapp.musically", versionCode: 2024801030, sha256: "a".repeat(64) },
  artifact: { name: "foxtok-engine.apk", certificateSha256: "b".repeat(64),
    size: apk.length, sha256: createHash("sha256").update(apk).digest("hex") },
};
const data = {
  beta: seal(source, privateKey, keyId),
  factory: seal({ ...source, channel: "stable", id: "engine-37-api2-bundle-126", sequence: 126, engineVersion: 37 }, privateKey, keyId),
  apk, keys, keyId, privateKey, sequence: 128,
};

test("Stable promotion preserves the entire Beta artifact descriptor", () => {
  const stable = readEnvelope(promote(data).envelope, keys);
  assert.deepEqual(stable.artifact, source.artifact);
  assert.equal(stable.channel, "stable");
  assert.equal(stable.sequence, 128);
});

test("promotion rejects changed bytes, wrong core, wrong signer and stale sequences", () => {
  assert.throws(() => promote({ ...data, apk: Buffer.alloc(apk.length) }));
  assert.throws(() => promote({ ...data, sequence: 126 }));
  assert.throws(() => promote({ ...data, expectedId: "beta-engine-38-api2-129" }));
  for (const patch of [
    { core: { ...source.core, sha256: "c".repeat(64) } },
    { artifact: { ...source.artifact, certificateSha256: "d".repeat(64) } },
    { engineVersion: 37 }, { id: "qa-stage" }, { channel: "stable" },
  ]) assert.throws(() => promote({ ...data, beta: seal({ ...source, ...patch }, privateKey, keyId) }));
  assert.throws(() => promote({ ...data, beta: { ...data.beta, signature: "AAAA" } }));
  assert.throws(() => promote({ ...data, factory: { ...data.factory, signature: "AAAA" } }));
  assert.throws(() => promote({ ...data, factory: data.beta }));
});

test("a Stable filename collision leaves the existing signed output intact", t => {
  const dir = mkdtempSync(join(tmpdir(), "foxtok-promotion-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const release = promote(data);
  const name = release.manifest.id + ".envelope.json";
  writeFileSync(join(dir, name), "prior release");
  assert.throws(() => savePromotion(dir, release, apk), { code: "EEXIST" });
  assert.deepEqual(readdirSync(dir), [name]);
  assert.equal(readFileSync(join(dir, name), "utf8"), "prior release");
});

test("an old signed baseline identifies the core without extending Beta or server validity", t => {
  const baseline = readEnvelope(data.factory, keys);
  const old = seal({ ...baseline, expiresAt: issuedAt + 600 }, privateKey, keyId);
  t.mock.method(Date, "now", () => (issuedAt + 1200) * 1000);
  assert.throws(() => readEnvelope(old, keys));
  assert.equal(promote({ ...data, factory: old }).manifest.engineVersion, 38);
  Date.now.mock.mockImplementation(() => (issuedAt + 4000) * 1000);
  assert.throws(() => promote({ ...data, factory: old }));
});
