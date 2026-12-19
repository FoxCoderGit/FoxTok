import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createApp } from "./app.mjs";
const configPath = resolve(process.env.FOXTOK_CONFIG || "data/server.json");
const config = JSON.parse(readFileSync(configPath, "utf8"));
config.dataDir = resolve(process.env.FOXTOK_DATA || config.dataDir || "data");
const { server } = createApp(config);
server.listen(config.port || 8787, config.host || "127.0.0.1", () =>
  console.log(`FoxTok listening at ${config.origin}`),
);
for (const sig of ["SIGTERM", "SIGINT"])
  process.on(sig, () => {
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(1), 10000).unref();
  });
