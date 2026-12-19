import { readFileSync, writeFileSync } from "node:fs";
import { seal } from "../server/src/protocol.mjs";
const [input, output] = process.argv.slice(2);
if (!input || !output)
  throw new Error("Usage: node tools/release.mjs manifest.json envelope.json");
const manifest = JSON.parse(readFileSync(input, "utf8"));
const key = readFileSync(
  process.env.FOXTOK_SIGNING_KEY || "data/release-private.pem",
  "utf8",
);
const envelope = seal(
  manifest,
  key,
  process.env.FOXTOK_KEY_ID || "foxtok-release-1",
);
writeFileSync(output, JSON.stringify(envelope, null, 2), { flag: "wx" });
console.log("Signed", manifest.id, "->", output);
