// HEL-1643 — what does a client of the dev proxy see when the upstream drops a chunked SSE response
// AFTER response headers were sent?
//
//   node frontend/scripts/dev-proxy-drop-probe.mjs [destroy|end-socket]
//
// Loads the REAL `frontend/vite.config.ts` proxy table (so the wired config is what is measured, not
// a copy), points it at a fake upstream that writes one SSE event and then drops the socket, and
// reports whether a client of the proxy sees the drop (`aborted` / error: green) or hangs forever
// (red; Vite's bundled http-proxy installs no close handler on the upstream response).
// Both servers bind OS-assigned free ports (listen(0)); no lane port is ever used.
//
// Exit code: 0 when the client observed the drop, 1 when it hung.
import http from "node:http";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import { createServer, loadConfigFromFile } from "vite";

const mode = process.argv[2] === "end-socket" ? "end-socket" : "destroy";
const HANG_AFTER_MS = 6000;
const frontendDir = resolve(dirname(fileURLToPath(import.meta.url)), "..");

const upstream = http.createServer((req, res) => {
  res.writeHead(200, { "Content-Type": "text/event-stream" });
  res.write("event: run-status\ndata: {}\n\n");
  setTimeout(() => {
    if (mode === "destroy") res.socket.destroy();
    else res.socket.end();
  }, 500);
});
await new Promise((ready) => upstream.listen(0, ready));
const upstreamPort = upstream.address().port;

// The config reads BACKEND_PORT at load time.
process.env.BACKEND_PORT = String(upstreamPort);
const loaded = await loadConfigFromFile(
  { command: "serve", mode: "development" },
  resolve(frontendDir, "vite.config.ts"),
  frontendDir,
);
if (!loaded) throw new Error("could not load frontend/vite.config.ts");

const vite = await createServer({
  configFile: false,
  root: frontendDir,
  logLevel: "silent",
  plugins: [],
  server: { ...loaded.config.server, port: 0, strictPort: false },
});
await vite.listen();
const viteAddress = vite.httpServer.address();
const vitePort = typeof viteAddress === "object" && viteAddress ? viteAddress.port : 0;

const started = Date.now();
const finish = async (verdict, observed) => {
  console.log(`${mode}: ${verdict} (${observed}) after ${Date.now() - started} ms`);
  await vite.close();
  upstream.close();
  process.exit(verdict === "OBSERVED" ? 0 : 1);
};

const hangTimer = setTimeout(
  () => finish("HANG", "no end, no error, no abort within " + HANG_AFTER_MS + " ms"),
  HANG_AFTER_MS,
);
let settled = false;
const seen = (observed) => {
  if (settled) return;
  settled = true;
  clearTimeout(hangTimer);
  finish("OBSERVED", observed);
};

http
  .get(`http://localhost:${vitePort}/api/x`, (res) => {
    console.log(`${mode}: status ${res.statusCode}`);
    res.on("data", (chunk) => console.log(`${mode}: chunk ${JSON.stringify(chunk.toString())}`));
    res.on("end", () => seen("client end"));
    res.on("aborted", () => seen("client aborted"));
    res.on("error", (e) => seen(`client error ${e.code}`));
  })
  .on("error", (e) => seen(`request error ${e.code}`));
