import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createApp } from "../server/src/app.mjs";
const config = JSON.parse(readFileSync("data/server.json", "utf8"));
config.adminPassword = readFileSync("data/admin-password.txt", "utf8").trim();
config.dataDir = resolve("data");
const { server } = createApp(config);
server.listen(config.port, config.host, () =>
  console.log(`FoxTok: ${config.origin}`),
);
