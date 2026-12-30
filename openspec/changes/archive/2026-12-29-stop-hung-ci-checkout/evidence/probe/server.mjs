// Premise probe: a git smart-http server in front of a bare repo, that can stall at a chosen point.
// Usage: node server.mjs <projectRoot> <mode> <stallCount> ; prints the port. Binds port 0 on loopback.
import http from "node:http";
import net from "node:net";
import { spawn } from "node:child_process";
const [root, mode, count] = process.argv.slice(2);
let stalls = Number(count ?? 1e9);
const log = (m) => console.error(`${new Date().toISOString()} ${m}`);
if (mode === "accept") {
  const s = net.createServer(() => log("accepted, silent"));
  s.listen(0, "127.0.0.1", () => console.log(s.address().port));
} else {
  const s = http.createServer((req, res) => {
    const url = new URL(req.url, "http://x");
    log(`${req.method} ${req.url}`);
    if (url.pathname.startsWith("/api/")) return res.writeHead(404).end();
    const isPost = req.method === "POST";
    const chunks = [];
    req.on("data", (c) => chunks.push(c));
    req.on("end", () => {
      const body = Buffer.concat(chunks);
      const isFetch = isPost && body.includes("command=fetch");
      const hit =
        stalls > 0 &&
        ((mode === "refs" && !isPost) ||
          (mode === "headers-sent" && !isPost) ||
          (mode === "post" && isPost) ||
          ((mode === "midpack" || mode === "trickle") && isFetch));
      if (hit) stalls--;
      if (hit && (mode === "refs" || mode === "post")) return log("STALL no answer");
      if (hit && mode === "headers-sent") {
        res.writeHead(200, { "content-type": "application/x-git-upload-pack-advertisement" });
        res.flushHeaders();
        return log("STALL after headers");
      }
      const p = spawn("git", ["http-backend"], {
        env: {
          PATH: process.env.PATH,
          GIT_PROJECT_ROOT: root,
          GIT_HTTP_EXPORT_ALL: "1",
          PATH_INFO: url.pathname,
          QUERY_STRING: url.search.slice(1),
          REQUEST_METHOD: req.method,
          CONTENT_TYPE: req.headers["content-type"] ?? "",
          GIT_PROTOCOL: req.headers["git-protocol"] ?? "",
          HTTP_CONTENT_ENCODING: req.headers["content-encoding"] ?? "",
          CONTENT_LENGTH: String(body.length),
        },
      });
      const out = [];
      p.stdout.on("data", (c) => out.push(c));
      p.on("close", () => {
        const all = Buffer.concat(out);
        const i = all.indexOf("\r\n\r\n");
        const headers = {};
        let status = 200;
        for (const l of all.subarray(0, i).toString().split("\r\n")) {
          const k = l.slice(0, l.indexOf(":"));
          const v = l.slice(l.indexOf(":") + 1).trim();
          if (k === "Status") status = parseInt(v);
          else headers[k] = v;
        }
        const payload = all.subarray(i + 4);
        res.writeHead(status, headers);
        if (!hit) return res.end(payload);
        res.write(payload.subarray(0, payload.length >> 1));
        log(`STALL ${mode} after half of ${payload.length}`);
        if (mode === "trickle") {
          let at = payload.length >> 1;
          const t = setInterval(() => res.write(payload.subarray(at, ++at)), 1000);
          res.on("close", () => clearInterval(t));
        }
      });
      p.stdin.end(body);
    });
  });
  s.listen(0, "127.0.0.1", () => console.log(s.address().port));
}
