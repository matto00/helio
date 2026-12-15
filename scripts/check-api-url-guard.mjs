#!/usr/bin/env node
// HEL-2117: fails when the root-relative `/api` URL guard in eslint.config.cjs is missing, overridden, or too loose.
// In prod the SPA (Firebase Hosting) and the API (Cloud Run) are different origins, so a browser URL that starts with
// `/api/` asks the SPA host and gets the HTML shell. Browser code must build such URLs with `apiUrl()` (or go through
// `httpClient`), and only `config/apiOrigin.ts` may read the raw `API_BASE_URL`.
//
// The check lints fixture snippets with ESLint's Node API against the REAL root config (so it is red when the rule is
// absent AND when a later config block overrides `no-restricted-syntax`). Exempt cases assert that NO
// `no-restricted-syntax` message appears (other rules may fire on a fixture), never that there are no messages at all.
//
// Usage: node scripts/check-api-url-guard.mjs [path/to/eslint.config.cjs]
// The optional config path lets the selftest aim it at a fixture config.

import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const { ESLint } = createRequire(resolve(repoRoot, "package.json"))("eslint");

const configArg = process.argv[2];
const eslint = new ESLint({
  cwd: repoRoot,
  ...(configArg ? { overrideConfigFile: resolve(configArg) } : {}),
});

const PROD = "frontend/src/features/x/Probe.tsx";
const PROD_TS = "frontend/src/services/probe.ts";
const PROPS = "no-restricted-properties";

// Each must report a `no-restricted-syntax` message.
const MUST_REPORT = [
  ["fetch of a string literal", PROD_TS, 'fetch("/api/x");'],
  ["fetch of a template literal", PROD_TS, "fetch(`/api/p/${id}/run-events`);"],
  ["EventSource", PROD_TS, 'new EventSource("/api/x");'],
  ["window.open", PROD_TS, 'window.open("/api/x");'],
  ["JSX img src", PROD, 'export const A = () => <img src="/api/x" />;'],
  ["bare const", PROD_TS, 'const u = "/api/x"; export default u;'],
  // HEL-2132 gap 1: a direct read of the raw API base outside config/env.ts (rule id no-restricted-properties).
  ["gap1 dot read", PROD_TS, "export const a = import.meta.env.VITE_API_BASE_URL;", PROPS],
  ["gap1 bracket read", PROD_TS, 'export const a = import.meta.env["VITE_API_BASE_URL"];', PROPS],
  [
    "gap1 destructured read",
    PROD_TS,
    "export const { VITE_API_BASE_URL } = import.meta.env;",
    PROPS,
  ],
  // HEL-2132 gap 2: a /api string outside the URL argument of an httpClient request method.
  ["gap2 second argument", PROD_TS, 'httpClient.post("/api/x", "/api/y");'],
  ["gap2 non-request member", PROD_TS, 'httpClient.foo("/api/x");'],
  ["gap2 getUri config url", PROD_TS, 'httpClient.getUri({ url: "/api/x" });'],
  ["gap2 request direct string", PROD_TS, 'httpClient.request("/api/x");'],
  // HEL-2132 gap 3: a template whose later literal part starts with /api.
  ["gap3 interpolation first", PROD_TS, "fetch(`${base}/api/x`);"],
  ["gap3 two interpolations", PROD_TS, "export const u = `${a}${b}/api`;"],
  // HEL-2135: a raw `/api/dashboards/${id}` template is reported even where the URL-argument exemption would allow it
  // (the shared builder in features/dashboards/services/dashboardApiPath.ts refuses a missing id; nothing else may
  // build such a path). Mutation (h) of the selftest compares this exact set of case names.
  ...[
    [
      "dashboards template as httpClient.get argument",
      "httpClient.get(`/api/dashboards/${id}/panels`);",
    ],
    [
      "dashboards template as httpClient.patch argument",
      "httpClient.patch(`/api/dashboards/${id}`, {});",
    ],
    [
      "dashboards template as httpClient.request url",
      "httpClient.request({ url: `/api/dashboards/${id}` });",
    ],
    ["dashboards template as apiUrl argument", "apiUrl(`/api/dashboards/${id}/export`);"],
  ].map(([name, code]) => [name, PROD_TS, code]),
];
// Each must report NO `no-restricted-syntax` message (other rules may fire).
const MUST_NOT_REPORT = [
  ["apiUrl() argument", PROD_TS, 'import { apiUrl } from "./apiUrl"; apiUrl("/api/x");'],
  ["httpClient.get() argument", PROD_TS, 'httpClient.get("/api/x");'],
  ["comment mention", PROD_TS, "// see /api/x\nexport const a = 1;"],
  ["lookalike /apiary", PROD_TS, 'export const a = "/apiary";'],
  ["bad snippet in a .test.ts file", "frontend/src/services/probe.test.ts", 'fetch("/api/x");'],
  ["bad snippet under a test/ folder", "frontend/src/features/x/test/probe.ts", 'fetch("/api/x");'],
  // HEL-2132: the raw API base may be read in config/env.ts only.
  [
    "gap1 read inside config/env.ts",
    "frontend/src/config/env.ts",
    "export const a = import.meta.env.VITE_API_BASE_URL;",
    PROPS,
  ],
  // HEL-2132: the URL argument of the request methods stays allowed.
  ["gap2 post url then body", PROD_TS, 'httpClient.post("/api/x", body);'],
  ["gap2 request config url", PROD_TS, 'httpClient.request({ url: "/api/x" });'],
  ["gap3 lookalike /apiary part", PROD_TS, "export const a = `${x}/apiary`;"],
  ["gap3 /api not at part start", PROD_TS, "export const a = `${x}?next=/api`;"],
  // HEL-2135: only a template that interpolates right after `/api/dashboards/` is reported by the new selector.
  ["dashboards list literal", PROD_TS, 'httpClient.get("/api/dashboards");'],
  ["dashboards literal path", PROD_TS, 'httpClient.post("/api/dashboards/apply-proposal", body);'],
  [
    "dashboards template without an expression",
    PROD_TS,
    "httpClient.get(`/api/dashboards/import`);",
  ],
  ["dashboards lookalike /api/dashboards-x", PROD_TS, "httpClient.get(`/api/dashboards-x/${id}`);"],
  [
    "dashboards path from the shared builder",
    PROD_TS,
    'httpClient.get(dashboardApiPath(id, "panels"));',
  ],
  [
    "dashboards template in the builder file with a reasoned disable",
    "frontend/src/features/dashboards/services/dashboardApiPath.ts",
    "// eslint-disable-next-line no-restricted-syntax -- the one builder\nexport const p = (id) => `/api/dashboards/${id}`;",
  ],
  [
    "dashboards template in a .test.ts file",
    "frontend/src/services/probe.test.ts",
    "httpClient.get(`/api/dashboards/${id}`);",
  ],
];
// `API_BASE_URL` imports: reported outside config/apiOrigin.ts, allowed inside it.
const IMPORT_SNIPPET =
  'import { API_BASE_URL } from "../config/env"; export const a = API_BASE_URL;';
const IMPORT_SNIPPET_ORIGIN =
  'import { API_BASE_URL } from "../config/env"; export const a = API_BASE_URL;';

async function messagesFor(filePath, code) {
  const [result] = await eslint.lintText(code, { filePath: resolve(repoRoot, filePath) });
  return result?.messages ?? [];
}

const failures = [];
for (const [name, path, code, ruleId = "no-restricted-syntax"] of MUST_REPORT) {
  const msgs = await messagesFor(path, code);
  if (!msgs.some((m) => m.ruleId === ruleId)) {
    failures.push(`${name}: expected a ${ruleId} report in ${path}, got none`);
  }
}
for (const [name, path, code, ruleId = "no-restricted-syntax"] of MUST_NOT_REPORT) {
  const msgs = await messagesFor(path, code);
  if (msgs.some((m) => m.ruleId === ruleId)) {
    failures.push(`${name}: unexpected ${ruleId} report in ${path}`);
  }
}
{
  // HEL-2132 gap 2: exactly ONE report, on the second argument (column 27), not a loose some().
  const code = 'httpClient.post("/api/x", "/api/y");';
  const hits = (await messagesFor(PROD_TS, code)).filter(
    (m) => m.ruleId === "no-restricted-syntax",
  );
  if (hits.length !== 1 || hits[0].column !== 27) {
    failures.push(
      `gap2 second argument position: expected exactly one report at column 27, got ${JSON.stringify(
        hits.map((m) => m.column),
      )}`,
    );
  }
}
{
  const reported = await messagesFor("frontend/src/services/foo.ts", IMPORT_SNIPPET);
  if (!reported.some((m) => m.ruleId === "no-restricted-imports")) {
    failures.push(
      "API_BASE_URL import: expected a no-restricted-imports report in services/foo.ts, got none",
    );
  }
  const allowed = await messagesFor("frontend/src/config/apiOrigin.ts", IMPORT_SNIPPET_ORIGIN);
  if (allowed.some((m) => m.ruleId === "no-restricted-imports")) {
    failures.push(
      "API_BASE_URL import: unexpected no-restricted-imports report in config/apiOrigin.ts",
    );
  }
}

if (failures.length > 0) {
  process.stderr.write(
    `check-api-url-guard FAILED — the root-relative /api URL guard is missing or overridden:\n${failures
      .map((f) => `  - ${f}`)
      .join("\n")}\n`,
  );
  process.exit(1);
}
process.stdout.write("check-api-url-guard: OK\n");
