// Selftest for check-hosting-headers.mjs (HEL-1859): the real firebase.json against a synthetic built dist passes, and
// every mutation (one per required header, the whole block, hash drift, a forbidden script source, an inline handler,
// form-action appearing, an enforced content policy, a foreign API origin) turns the check red.
import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

import { checkHostingHeaders, inlineScriptHashes } from "./check-hosting-headers.mjs";
import hostingHeaders from "./lib/hosting-headers.cjs";
import { GREEN_FORMS, RED_FORMS } from "./check-hosting-headers.selftest.html-cases.mjs";

const REPO_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const REAL = JSON.parse(readFileSync(join(REPO_ROOT, "frontend/firebase.json"), "utf8"));

const html = (inline) =>
  `<!doctype html><html><head>${inline.map((s) => `<script>${s}</script>`).join("")}` +
  `<script type="module" src="/assets/x.js"></script></head><body><div id="root"></div></body></html>`;
// The shared font-stylesheet promotion script (what fontPromotePlugin inserts into every page), recognised by what it selects.
const FONT = `var l=document.querySelector('link[rel="stylesheet"][media="print"]');`;
const PAGES = {
  "index.html": html(["var a=1;", FONT]),
  "app.html": html(["var b=1;", FONT]),
  "privacy.html": html(["var c=1;", FONT]),
  "terms.html": html(["var c=1;", FONT]),
};

/** The real config with the script hashes replaced by those of the synthetic pages. */
function goodConfig() {
  const config = structuredClone(REAL);
  const hashes = new Set();
  for (const page of Object.values(PAGES)) for (const h of inlineScriptHashes(page)) hashes.add(h);
  const list = [...hashes].map((h) => `'${h}'`).join(" ");
  for (const rule of config.hosting.headers)
    for (const h of rule.headers)
      if (h.key === "Content-Security-Policy-Report-Only")
        h.value = h.value.replace(/script-src [^;]+/, `script-src 'self' ${list}`);
  return config;
}

function dist(pages = PAGES) {
  const dir = mkdtempSync(join(tmpdir(), "hosting-headers-selftest-"));
  for (const [name, body] of Object.entries(pages)) writeFileSync(join(dir, name), body);
  mkdirSync(join(dir, "assets"));
  return dir;
}

const globalBlock = (config) =>
  config.hosting.headers.find(
    (r) => r.source === "**" && r.headers.some((h) => h.key === "Content-Security-Policy"),
  );
const edit = (config, key, fn) => {
  const h = globalBlock(config).headers.find((x) => x.key === key);
  h.value = fn(h.value);
  return config;
};

function run(config, { pages, env } = {}) {
  const dir = dist(pages);
  try {
    return checkHostingHeaders({
      distDir: dir,
      firebaseJson: JSON.stringify(config),
      env: env ?? {},
    });
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

let failures = 0;
function expectRed(name, config, extra, mention) {
  const errors = run(config, extra);
  try {
    assert.ok(errors.length > 0, `${name}: expected the check to fail, it passed`);
    if (mention)
      assert.ok(
        errors.join("\n").toLowerCase().includes(mention.toLowerCase()),
        `${name}: errors should mention ${mention}: ${errors.join(" | ")}`,
      );
    console.log(`ok   ${name}`);
  } catch (e) {
    failures++;
    console.error(`FAIL ${e.message}`);
  }
}

// The allow-list is fixed, sorted (a diff shows exactly what was added) and free of duplicates.
for (const [ns, names] of Object.entries(hostingHeaders.ALLOWED_ELEMENTS ?? { missing: [] })) {
  try {
    assert.deepEqual(
      names,
      [...new Set(names)].sort(),
      `ALLOWED_ELEMENTS.${ns} is sorted and unique`,
    );
    console.log(`ok   ALLOWED_ELEMENTS.${ns} is sorted and unique`);
  } catch (e) {
    failures++;
    console.error(`FAIL ${e.message}`);
  }
}

// The clean case.
{
  const errors = run(goodConfig());
  try {
    assert.deepEqual(errors, []);
    console.log("ok   clean build and config pass");
  } catch {
    failures++;
    console.error(`FAIL clean: ${errors.join(" | ")}`);
  }
}
{
  const errors = run(goodConfig(), {
    env: {
      VITE_API_BASE_URL: "https://api.helioapp.dev",
      VITE_MCP_ORIGIN: "https://mcp.helioapp.dev/",
    },
  });
  try {
    assert.deepEqual(errors, []);
    console.log("ok   the build's own origins pass");
  } catch {
    failures++;
    console.error(`FAIL origins: ${errors.join(" | ")}`);
  }
}

// One mutation per required header, and the whole block.
for (const key of [
  "Content-Security-Policy",
  "Content-Security-Policy-Report-Only",
  "X-Frame-Options",
  "X-Content-Type-Options",
  "Referrer-Policy",
  "Permissions-Policy",
]) {
  const config = goodConfig();
  const block = globalBlock(config);
  block.headers = block.headers.filter((h) => h.key !== key);
  expectRed(`removing ${key}`, config, undefined, key);
}
{
  const config = goodConfig();
  config.hosting.headers = config.hosting.headers.filter((r) => r !== globalBlock(config));
  expectRed("removing the whole global block", config);
}
expectRed(
  "weakening X-Frame-Options",
  edit(goodConfig(), "X-Frame-Options", () => "SAMEORIGIN"),
  undefined,
  "X-Frame-Options",
);
expectRed(
  "weakening nosniff",
  edit(goodConfig(), "X-Content-Type-Options", () => "none"),
  undefined,
  "X-Content-Type-Options",
);
expectRed(
  "framing allowed",
  edit(goodConfig(), "Content-Security-Policy", () => "frame-ancestors *"),
  undefined,
  "frame-ancestors",
);
{
  const config = goodConfig();
  config.hosting.headers.push({
    source: "/connect/**",
    headers: [{ key: "X-Frame-Options", value: "ALLOWALL" }],
  });
  expectRed("a later block weakening /connect/**", config, undefined, "X-Frame-Options");
}
{
  const config = goodConfig();
  config.hosting.headers = config.hosting.headers.filter(
    (r) => !(r.regex ?? r.source ?? "").includes("verify-email"),
  );
  expectRed("a token page losing its no-referrer block", config, undefined, "no-referrer");
}

// The content policy.
expectRed(
  "hash drift",
  goodConfig(),
  { pages: { ...PAGES, "app.html": html(["var b=2;", FONT]) } },
  "hash",
);
// CodeQL (js/bad-tag-filter): an inline script written `<SCRIPT>` or closed with `</script >` must be hashed like any other.
for (const [name, tag] of [
  ["an upper-case <SCRIPT> inline script", "<SCRIPT>var evil=1;</SCRIPT>"],
  ["an inline script closed with `</script >`", "<script>var evil=2;</script >"],
  ["an inline script closed with `</script foo>`", "<script>var evil=3;</script foo>"],
])
  expectRed(
    name,
    goodConfig(),
    { pages: { ...PAGES, "terms.html": PAGES["terms.html"].replace("</head>", `${tag}</head>`) } },
    "no hash in script-src",
  );
// Cycle 5: the shared script must be on EVERY page, byte-identical (each other page still uses its hash, so the hash checks alone pass).
expectRed(
  "a page losing the font promotion script",
  goodConfig(),
  { pages: { ...PAGES, "terms.html": html(["var c=1;"]) } },
  "font stylesheet promotion script",
);
expectRed(
  "a page with a different font promotion script",
  (() => {
    const config = goodConfig();
    const other = `${FONT} /* x */`;
    edit(config, "Content-Security-Policy-Report-Only", (v) =>
      v.replace("script-src 'self'", `script-src 'self' '${inlineScriptHashes(html([other]))[0]}'`),
    );
    return config;
  })(),
  { pages: { ...PAGES, "privacy.html": html(["var c=1;", `${FONT} /* x */`]) } },
  "differs between",
);
expectRed(
  "a stale hash",
  edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) =>
    v.replace(
      "script-src 'self'",
      "script-src 'self' 'sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA='",
    ),
  ),
  undefined,
  "matches no inline script",
);
for (const bad of [
  "'unsafe-inline'",
  "'unsafe-eval'",
  "'unsafe-hashes'",
  "https://cdn.example.com",
  "*",
])
  expectRed(
    `script-src with ${bad}`,
    edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) =>
      v.replace("script-src 'self'", `script-src 'self' ${bad}`),
    ),
    undefined,
    "script-src",
  );
for (const [name, loosened, removed] of [
  ["default-src", "default-src 'self' https:", "default-src 'self'; "],
  ["object-src", "object-src 'self'", "object-src 'none'; "],
  ["base-uri", "base-uri *", "base-uri 'self'; "],
  ["frame-src", "frame-src https:", "frame-src 'none'; "],
]) {
  const original = {
    "default-src": "default-src 'self'",
    "object-src": "object-src 'none'",
    "base-uri": "base-uri 'self'",
    "frame-src": "frame-src 'none'",
  }[name];
  expectRed(
    `${name} loosened`,
    edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) => v.replace(original, loosened)),
    undefined,
    `${name} must be exactly`,
  );
  expectRed(
    `${name} removed`,
    edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) => v.replace(removed, "")),
    undefined,
    `${name} must be exactly`,
  );
}
expectRed(
  "form-action appearing",
  edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) => `${v}; form-action 'self'`),
  undefined,
  "form-action",
);
expectRed(
  "an inline event handler",
  goodConfig(),
  {
    pages: {
      ...PAGES,
      "index.html": PAGES["index.html"].replace("<body>", '<body onclick="x()">'),
    },
  },
  "handler",
);
expectRed(
  "a javascript: URL",
  goodConfig(),
  {
    pages: {
      ...PAGES,
      "terms.html": PAGES["terms.html"].replace("<body>", '<body><a href="javascript:x()">'),
    },
  },
  "javascript:",
);
// Every decision about the markup comes from one HTML parse (skeptic-final-3): the forms, and what Chromium did with each
// under the real policy, are in html-cases.mjs and the archived mutation-evidence.txt.
const withFragment = (fragment) => ({
  pages: { ...PAGES, "terms.html": PAGES["terms.html"].replace("</body>", `${fragment}</body>`) },
});
for (const [name, fragment, mention] of RED_FORMS)
  expectRed(name, goodConfig(), withFragment(fragment), mention);
for (const [name, fragment] of GREEN_FORMS) {
  const errors = run(goodConfig(), withFragment(fragment));
  try {
    assert.deepEqual(errors, [], `${name}: expected the check to pass`);
    console.log(`ok   ${name} passes`);
  } catch (e) {
    failures++;
    console.error(`FAIL ${e.message}`);
  }
}
{
  const config = goodConfig();
  const ro = globalBlock(config).headers.find(
    (h) => h.key === "Content-Security-Policy-Report-Only",
  );
  globalBlock(config).headers = globalBlock(config).headers.filter((h) => h !== ro);
  globalBlock(config).headers.find((h) => h.key === "Content-Security-Policy").value =
    `frame-ancestors 'none'; ${ro.value}`;
  expectRed("the content policy enforced", config, undefined, "report-only");
}
expectRed(
  "a different API origin than the build's",
  goodConfig(),
  { env: { VITE_API_BASE_URL: "https://api.other.example" } },
  "connect-src",
);
// Guard (it passes with the exact-equality test and would fail with a prefix or substring test): the policy names a
// LOOKALIKE of the build's API origin, which a startsWith/includes-on-a-string check would accept.
expectRed(
  "connect-src naming a lookalike of the API origin",
  edit(goodConfig(), "Content-Security-Policy-Report-Only", (v) =>
    v.replace(/connect-src [^;]+/, (d) =>
      d.replace("https://api.helioapp.dev", "https://api.helioapp.dev.evil.example"),
    ),
  ),
  { env: { VITE_API_BASE_URL: "https://api.helioapp.dev" } },
  "connect-src",
);
expectRed(
  "a different MCP origin than the build's",
  goodConfig(),
  { env: { VITE_MCP_ORIGIN: "https://mcp.other.example" } },
  "connect-src",
);

if (failures > 0) {
  console.error(`check-hosting-headers selftest: ${failures} failure(s)`);
  process.exit(1);
}
console.log("check-hosting-headers selftest: OK");
