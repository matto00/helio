#!/usr/bin/env node
// A fake Maven repository for simulating a rate-limited Maven Central against the image build's sbt step
// (HEL-2142). Not part of any build: it is the harness behind openspec/changes/*harden-docker-sbt-dependency-fetch*
// evidence. Answers a configurable status for requests whose path matches a pattern, and otherwise proxies GET/HEAD
// to a real upstream (default Maven Central). Every request is logged to stdout as `METHOD path -> status`.
//
//   node scripts/docker-sbt-fake-repo.mjs --port 18401 [--upstream https://repo1.maven.org] [--prefix /maven2]
//        [--match <pattern>] [--status 429] [--first <K>] [--hang] [--offline]
//
//   --match   requests whose path matches this literal pattern are "limited" (default: none); ^ start, $ end, \ escapes
//   --status  status answered to a limited request (default 429)
//   --first K only the first K limited requests are answered with --status; later ones are proxied (default: always)
//   --hang    a limited request is accepted and never answered (a stalled server), instead of answering --status
//   --corrupt <pattern> (same syntax as --match) a proxied 200 whose path matches gets one extra byte appended (a checksum-mismatch probe)
//   --strip-checksum-headers  drop x-checksum-* and etag headers from proxied responses (so a client must read .sha1 files)
//   --offline never contact the upstream: unlimited requests answer 404 (a refusal-free dead mirror)
import { pathMatcher } from "./docker-sbt-path-matcher.mjs";
import http from "node:http";
import https from "node:https";

const args = new Map();
const argv = process.argv.slice(2);
for (let i = 0; i < argv.length; i++) {
  if (!argv[i].startsWith("--")) continue;
  const next = argv[i + 1];
  if (next === undefined || next.startsWith("--")) args.set(argv[i], "true");
  else {
    args.set(argv[i], next);
    i++;
  }
}

const port = Number(args.get("--port") ?? 18401);
const upstream = new URL(args.get("--upstream") ?? "https://repo1.maven.org");
const prefix = args.get("--prefix") ?? "/maven2";
const match = args.has("--match") ? pathMatcher(args.get("--match")) : null;
const status = Number(args.get("--status") ?? 429);
const first = args.has("--first") ? Number(args.get("--first")) : Infinity;
const hang = args.has("--hang");
const offline = args.has("--offline");
const stripChecksumHeaders = args.has("--strip-checksum-headers");
const corrupt = args.has("--corrupt") ? pathMatcher(args.get("--corrupt")) : null;
let limitedSeen = 0;

function log(line) {
  process.stdout.write(`${line}\n`);
}

const server = http.createServer((req, res) => {
  const path = req.url ?? "/";
  const limited = match !== null && match(path) && limitedSeen < first;
  if (limited) {
    limitedSeen++;
    if (hang) {
      log(`${req.method} ${path} -> HANG`);
      return; // accept and never answer; the client's read timeout must fire
    }
    log(`${req.method} ${path} -> ${status}`);
    res.writeHead(status, { "Retry-After": "1", "Content-Type": "text/plain" });
    res.end("rate limited by the fake repository\n");
    return;
  }
  if (offline || (req.method !== "GET" && req.method !== "HEAD")) {
    log(`${req.method} ${path} -> 404`);
    res.writeHead(404);
    res.end();
    return;
  }
  const upstreamPath = path.startsWith(prefix) ? path : `${prefix}${path}`;
  const up = https.request(
    {
      host: upstream.hostname,
      path: upstreamPath,
      method: req.method,
      headers: { "user-agent": "hel2142-fake-repo" },
    },
    (upRes) => {
      if (corrupt !== null && corrupt(path) && upRes.statusCode === 200) {
        const chunks = [];
        upRes.on("data", (c) => chunks.push(c));
        upRes.on("end", () => {
          const body = Buffer.concat([...chunks, Buffer.from("X")]); // one extra byte: the checksum no longer matches
          log(`${req.method} ${path} -> 200 (proxied, CORRUPTED)`);
          res.writeHead(200, { "Content-Length": body.length });
          res.end(body);
        });
        return;
      }
      log(`${req.method} ${path} -> ${upRes.statusCode} (proxied)`);
      const headers = { ...upRes.headers };
      if (stripChecksumHeaders) {
        for (const h of Object.keys(headers))
          if (h.startsWith("x-checksum") || h === "etag") delete headers[h];
      }
      res.writeHead(upRes.statusCode ?? 502, headers);
      upRes.pipe(res);
    },
  );
  up.setTimeout(30000, () => up.destroy(new Error("upstream timeout")));
  up.on("error", (e) => {
    log(`${req.method} ${path} -> 502 (${e.message})`);
    if (!res.headersSent) res.writeHead(502);
    res.end();
  });
  up.end();
});

server.listen(port, "127.0.0.1", () =>
  log(`fake repository listening on 127.0.0.1:${port} pid ${process.pid}`),
);
