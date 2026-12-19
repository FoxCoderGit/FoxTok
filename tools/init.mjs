import { generateKeyPairSync, randomBytes } from "node:crypto";
import { mkdirSync, writeFileSync, existsSync } from "node:fs";
import { resolve } from "node:path";
const dir = resolve(process.argv[2] || "data");
mkdirSync(dir, { recursive: true });
if (existsSync(`${dir}/server.json`))
  throw new Error("Configuration already exists; refusing to overwrite keys");
const keys = generateKeyPairSync("ec", {
  namedCurve: "prime256v1",
  privateKeyEncoding: { type: "pkcs8", format: "pem" },
  publicKeyEncoding: { type: "spki", format: "pem" },
});
const id = "foxtok-release-1";
writeFileSync(`${dir}/release-private.pem`, keys.privateKey, {
  mode: 0o600,
  flag: "wx",
});
writeFileSync(
  `${dir}/trusted-keys.json`,
  JSON.stringify({ [id]: keys.publicKey }, null, 2),
  { mode: 0o600, flag: "wx" },
);
writeFileSync(
  `${dir}/admin-password.txt`,
  randomBytes(24).toString("base64url"),
  { mode: 0o600, flag: "wx" },
);
// A separate launcher injects the initial password; it is never written to the tracked configuration.
writeFileSync(
  `${dir}/server.json`,
  JSON.stringify(
    {
      host: "127.0.0.1",
      port: 8787,
      origin: "http://127.0.0.1:8787",
      dataDir: dir,
      trustedKeys: { [id]: keys.publicKey },
    },
    null,
    2,
  ),
  { mode: 0o600, flag: "wx" },
);
console.log(
  "Created signing key, public trust store and administrator password in",
  dir,
);
