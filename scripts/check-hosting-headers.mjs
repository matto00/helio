#!/usr/bin/env node
// check-hosting-headers (HEL-1859): asserts the response headers `frontend/firebase.json` gives every route, against the
// BUILT html in frontend/dist (the hashes in the policy are of the built inline scripts, so only a build can check them).
//   - Every route type carries an enforced `Content-Security-Policy: frame-ancestors 'none'`, `X-Frame-Options: DENY`,
//     `X-Content-Type-Options: nosniff`, a Permissions-Policy that leaves the clipboard and fullscreen alone, the right
//     Referrer-Policy (`no-referrer` for every page in frontend/src/hosting/tokenPages.json), and the content policy in
//     `Content-Security-Policy-Report-Only`. Effective means firebase's own combination: every matching block, last wins.
//   - The content policy's script-src is 'self' plus sha256 hashes only; each inline script of each built html file has its
//     hash there and each hash matches an inline script; no inline event handler or `javascript:` URL is in the html.
//     All of it is read from ONE HTML parse (parse5, a devDependency of frontend/), never with a regex over the markup.
//   - `form-action` is left out ON PURPOSE: the MCP consent page submits a real form to the MCP origin, which answers 302 to
//     the connecting client's own redirect URI (any allowed https host or loopback http) and Chromium applies form-action to
//     that redirect too, so no list covers it. If someone adds it, this fails until that decision is revisited.
//   - With VITE_API_BASE_URL / VITE_MCP_ORIGIN in the environment (the frontend deploy): their origins must be in connect-src
//     and the API's in report-uri. No value is ever printed.
// HEL-2167 (enforcing the policy) needs more than flipping REPORT_ONLY, which only turns off the "enforcing header is exactly
// frame-ancestors" assertion: it must also assert the joined enforcing header, make the Report-Only requirement conditional and
// read the policy checks below from the enforcing header (design.md, "What HEL-2167 must change to enforce").
// Usage: node scripts/check-hosting-headers.mjs [distDir]      node scripts/check-hosting-headers.mjs --print-hashes [distDir]
import { createHash } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

import hostingHeaders from "./lib/hosting-headers.cjs";

const { effectiveHeaders, inlineScriptTexts, inspectHtml } = hostingHeaders;
const REPO_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");

/** The switch HEL-2167 flips, with the other changes listed above: true while the content policy ships in `Content-Security-Policy-Report-Only`. */
export const REPORT_ONLY = true;

// The directives with exactly one value, which loosening would silently widen the whole policy (default-src is the
// fallback of every directive the policy does not name).
const FIXED_DIRECTIVES = [
  ["default-src", "'self'"],
  ["object-src", "'none'"],
  ["base-uri", "'self'"],
  ["frame-src", "'none'"],
];

const HTML_FILES = ["index.html", "app.html", "privacy.html", "terms.html"];
const DEFAULT_API_ORIGIN = "https://api.helioapp.dev";
const FRAME_ANCESTORS = "frame-ancestors 'none'";

const tokenPages = JSON.parse(
  readFileSync(join(REPO_ROOT, "frontend/src/hosting/tokenPages.json"), "utf8"),
);
const tokenPaths = tokenPages.map((p) => new URL(p.sampleUrl, "https://x.example").pathname);

/** `[path, expected Referrer-Policy]` for every route type. */
const ROUTES = [
  ...[
    "/",
    "/home",
    "/dashboards/abc",
    "/privacy",
    "/terms",
    "/connect/mcp",
    "/login",
    "/assets/index-abc.js",
    "/sw.js",
  ].map((p) => [p, "strict-origin-when-cross-origin"]),
  ...tokenPaths.flatMap((p) => [
    [p, "no-referrer"],
    [`${p}/`, "no-referrer"],
  ]),
];

const hashOfText = (text) => `sha256-${createHash("sha256").update(text, "utf8").digest("base64")}`;

/** sha256 hashes (CSP form) of every inline script that runs. */
export function inlineScriptHashes(html) {
  return inlineScriptTexts(html).map(hashOfText);
}

/** The font-stylesheet promotion script (frontend/src/landing/fontPromotePlugin.ts) is recognised by what it selects. */
const FONT_PROMOTE_MARK = '[media="print"]';

const directivesOf = (policy) =>
  new Map(
    policy
      .split(";")
      .map((d) => d.trim())
      .filter(Boolean)
      .map((d) => [d.split(/\s+/)[0], d.split(/\s+/).slice(1)]),
  );

const originOf = (value) => {
  if (!value || !/^https?:\/\//i.test(value)) return null;
  try {
    return new URL(value).origin;
  } catch {
    return null;
  }
};

export function checkHostingHeaders({ distDir, firebaseJson, env = {} }) {
  const errors = new Set();
  const fail = (m) => errors.add(m);
  const hosting = JSON.parse(firebaseJson).hosting;

  for (const [path, referrer] of ROUTES) {
    const h = effectiveHeaders(hosting, path);
    const csp = h["content-security-policy"];
    if (csp === undefined) fail(`${path}: Content-Security-Policy is missing`);
    else if (REPORT_ONLY && csp !== FRAME_ANCESTORS)
      fail(
        `${path}: Content-Security-Policy must be exactly "${FRAME_ANCESTORS}" (the content policy ships in Content-Security-Policy-Report-Only), got a different value`,
      );
    if (h["x-frame-options"] !== "DENY") fail(`${path}: X-Frame-Options must be DENY`);
    if (h["x-content-type-options"] !== "nosniff")
      fail(`${path}: X-Content-Type-Options must be nosniff`);
    if (h["referrer-policy"] !== referrer) fail(`${path}: Referrer-Policy must be ${referrer}`);
    const perms = h["permissions-policy"];
    if (perms === undefined) fail(`${path}: Permissions-Policy is missing`);
    else if (/clipboard|fullscreen/.test(perms))
      fail(`${path}: Permissions-Policy restricts the clipboard or fullscreen, which the app uses`);
    if (h["content-security-policy-report-only"] === undefined)
      fail(`${path}: Content-Security-Policy-Report-Only is missing`);
  }

  const policy = effectiveHeaders(hosting, "/home")["content-security-policy-report-only"];
  if (policy !== undefined) {
    const d = directivesOf(policy);
    if (d.has("form-action"))
      fail(
        "the policy has form-action: it was left out on purpose (the MCP consent form is redirected to client-chosen hosts)",
      );
    for (const [name, want] of FIXED_DIRECTIVES) {
      const got = (d.get(name) ?? []).join(" ");
      if (got !== want)
        fail(`${name} must be exactly ${want}, got ${got === "" ? "nothing" : got}`);
    }
    const scriptSrc = d.get("script-src") ?? [];
    if (!scriptSrc.includes("'self'")) fail("script-src lacks 'self'");
    for (const token of scriptSrc)
      if (token !== "'self'" && !/^'sha256-[A-Za-z0-9+/]+=*'$/.test(token))
        fail(`script-src allows ${token}: only 'self' and sha256 hashes are allowed`);
    const img = d.get("img-src") ?? [];
    if (!img.includes("data:") || !img.includes("https:"))
      fail("img-src must allow data: and https: (owner ruling)");

    const apiOrigin = originOf(env.VITE_API_BASE_URL) ?? DEFAULT_API_ORIGIN;
    const connect = d.get("connect-src") ?? [];
    // Exact equality with one token of the directive (an array of source expressions), never a substring test of a URL.
    if (!connect.some((source) => source === apiOrigin))
      fail("connect-src does not name the API origin of this build");
    const report = (d.get("report-uri") ?? []).join(" ");
    if (report !== `${apiOrigin}/api/csp-reports`)
      fail("report-uri is not the API origin of this build + /api/csp-reports");
    const mcp = originOf(env.VITE_MCP_ORIGIN);
    if (mcp && !connect.some((source) => source === mcp))
      fail("connect-src does not name the MCP origin of this build");

    const policyHashes = new Set(
      scriptSrc.filter((t) => t.startsWith("'sha256-")).map((t) => t.slice(1, -1)),
    );
    const builtHashes = new Set();
    const fontScriptHashes = new Set();
    for (const file of HTML_FILES) {
      const path = join(distDir, file);
      if (!existsSync(path)) {
        fail(`${file} is missing from the build`);
        continue;
      }
      const html = readFileSync(path, "utf8");
      // One parse answers all of it (scripts/lib/hosting-headers.cjs, `inspectHtml`); no regex runs over the html here.
      const found = inspectHtml(html);
      for (const hash of found.scripts.map(hashOfText)) {
        builtHashes.add(hash);
        if (!policyHashes.has(hash))
          fail(`${file}: an inline script has no hash in script-src (${hash})`);
      }
      const fontScripts = found.scripts.filter((t) => t.includes(FONT_PROMOTE_MARK));
      if (fontScripts.length !== 1)
        fail(
          `${file}: expected exactly one font stylesheet promotion script, found ${fontScripts.length}`,
        );
      for (const t of fontScripts) fontScriptHashes.add(hashOfText(t));
      for (const h of found.handlers)
        fail(`${file}: inline event handler ${h} cannot be allowed by a hash`);
      for (const u of found.javascriptUrls) fail(`${file}: a javascript: URL (${u})`);
      // Forms the parse cannot settle (an unclosed script): fail rather than pass silently.
      for (const a of found.ambiguous) fail(`${file}: ambiguous, ${a}`);
      // Only the elements the four static pages are made of (ALLOWED_ELEMENTS): anything else is refused, named, with where to add it.
      for (const el of found.unlisted)
        fail(
          `${file} uses ${el}, which is not in ALLOWED_ELEMENTS (scripts/lib/hosting-headers.cjs); add it there only if it cannot run script, or review how the check covers it${el === "<base>" ? " (a <base> would change what every relative path means)" : ""}`,
        );
      // Scripts load from the site itself: a path on our own origin, nothing else (data:, blob:, //host, any absolute URL).
      for (const src of found.foreignSources)
        fail(
          `${file}: script source ${src} is not a path on our own site (a script must load from "/...")`,
        );
    }
    if (fontScriptHashes.size > 1)
      fail("the font stylesheet promotion script differs between the built pages (one hash only)");
    for (const hash of policyHashes)
      if (!builtHashes.has(hash))
        fail(`script-src hash ${hash} matches no inline script of the built html`);
  }
  return [...errors];
}

function main() {
  const args = process.argv.slice(2);
  const printHashes = args.includes("--print-hashes");
  const distDir = resolve(
    args.find((a) => !a.startsWith("--")) ?? join(REPO_ROOT, "frontend/dist"),
  );
  if (printHashes) {
    const all = new Set();
    for (const f of HTML_FILES)
      for (const h of inlineScriptHashes(readFileSync(join(distDir, f), "utf8"))) all.add(h);
    console.log([...all].map((h) => `'${h}'`).join(" "));
    return;
  }
  const errors = checkHostingHeaders({
    distDir,
    firebaseJson: readFileSync(join(REPO_ROOT, "frontend/firebase.json"), "utf8"),
    env: process.env,
  });
  if (errors.length > 0) {
    console.error("check-hosting-headers: FAILED\n");
    for (const e of errors) console.error(`  - ${e}`);
    process.exit(1);
  }
  console.log(`check-hosting-headers: OK (${distDir})`);
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) main();
