// Standalone loopback service using the same handler and store as production.
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { createApp } from "../server/src/app.mjs";

const config = JSON.parse(readFileSync(".local/update-qa/server.json", "utf8"));
if (config.origin !== "https://10.0.2.2:18789" ||
    resolve(config.dataDir) !== resolve(".local/update-qa/state")) {
  throw new Error("Isolated QA config required");
}
const behindProxy = process.env.FOXTOK_QA_PROXY === "1";
if (behindProxy) delete config.tls;
const { server } = createApp(config);
if (!behindProxy && process.env.FOXTOK_QA_TLS12 === "1") {
  server.setSecureContext({
    key: readFileSync(config.tls.key), cert: readFileSync(config.tls.cert),
    minVersion: "TLSv1.2", maxVersion: "TLSv1.2",
  });
}
server.on("request", (request, response) => {
  if (request.url.startsWith("/v1/artifacts/")) {
    response.on("finish", () => console.log("QA artifact", response.statusCode));
  }
});
server.on("secureConnection", socket => {
  socket.setMaxSendFragment(4096);
});
server.on("tlsClientError", error => console.error("QA TLS error", error.code));
server.listen(behindProxy ? 18790 : 18789, "127.0.0.1", () => console.log("Isolated update QA ready"));
