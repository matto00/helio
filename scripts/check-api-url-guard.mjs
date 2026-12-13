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

// Each must report a `no-restricted-syntax` message.
const MUST_REPORT = [
  ["fetch of a string literal", PROD_TS, 'fetch("/api/x");'],
  ["fetch of a template literal", PROD_TS, "fetch(`/api/p/${id}/run-events`);"],
  ["EventSource", PROD_TS, 'new EventSource("/api/x");'],
  ["window.open", PROD_TS, 'window.open("/api/x");'],
  ["JSX img src", PROD, 'export const A = () => <img src="/api/x" />;'],
  ["bare const", PROD_TS, 'const u = "/api/x"; export default u;'],
];
// Each must report NO `no-restricted-syntax` message (other rules may fire).
const MUST_NOT_REPORT = [
  ["apiUrl() argument", PROD_TS, 'import { apiUrl } from "./apiUrl"; apiUrl("/api/x");'],
  ["httpClient.get() argument", PROD_TS, 'httpClient.get("/api/x");'],
  ["comment mention", PROD_TS, "// see /api/x\nexport const a = 1;"],
  ["lookalike /apiary", PROD_TS, 'export const a = "/apiary";'],
  ["bad snippet in a .test.ts file", "frontend/src/services/probe.test.ts", 'fetch("/api/x");'],
  ["bad snippet under a test/ folder", "frontend/src/features/x/test/probe.ts", 'fetch("/api/x");'],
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
for (const [name, path, code] of MUST_REPORT) {
  const msgs = await messagesFor(path, code);
  if (!msgs.some((m) => m.ruleId === "no-restricted-syntax")) {
    failures.push(`${name}: expected a no-restricted-syntax report in ${path}, got none`);
  }
}
for (const [name, path, code] of MUST_NOT_REPORT) {
  const msgs = await messagesFor(path, code);
  if (msgs.some((m) => m.ruleId === "no-restricted-syntax")) {
    failures.push(`${name}: unexpected no-restricted-syntax report in ${path}`);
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
