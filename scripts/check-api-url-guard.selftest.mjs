#!/usr/bin/env node
// Self-test for scripts/check-api-url-guard.mjs (HEL-2117). Proves the check is green on the real config and RED when
// (b) the no-restricted-syntax guard block is removed, (c) a later block overrides no-restricted-syntax for
// frontend/src/** with different selectors (the override hazard), (d) the no-restricted-imports entry is removed.
// Fixture configs load the REAL config by absolute path, live under os.tmpdir() (never in-repo), and are removed after.

import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const repoRoot = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const guard = join(repoRoot, "scripts", "check-api-url-guard.mjs");
const realConfig = join(repoRoot, "eslint.config.cjs");

let failed = 0;
function record(name, ok, detail) {
  if (!ok) {
    failed++;
    process.stderr.write(`FAIL: ${name}${detail ? ` — ${detail}` : ""}\n`);
  }
}
const run = (...args) => spawnSync(process.execPath, [guard, ...args], { encoding: "utf8" });

// (a) real config -> green
const real = run();
record("(a) real config passes", real.status === 0, `${real.stdout}${real.stderr}`);

function redOn(name, configSource, expectInStderr) {
  const dir = mkdtempSync(join(tmpdir(), "api-url-guard-selftest-"));
  try {
    const fixture = join(dir, "eslint.config.cjs");
    writeFileSync(fixture, configSource);
    const res = run(fixture);
    record(`${name} is rejected`, res.status !== 0, `exit ${res.status}: ${res.stdout}`);
    record(`${name} names the failing case`, res.stderr.includes(expectInStderr), res.stderr);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const loadReal = `const real = require(${JSON.stringify(realConfig)});\n`;

// (b) the guard block removed
redOn(
  "(b) config without the no-restricted-syntax guard",
  `${loadReal}module.exports = real.filter((b) => !(b.rules && b.rules["no-restricted-syntax"]));\n`,
  "expected a no-restricted-syntax report",
);

// (c) a later block replaces no-restricted-syntax for the same files with an unrelated selector
redOn(
  "(c) config with a later no-restricted-syntax override",
  `${loadReal}module.exports = [
  ...real,
  {
    files: ["frontend/src/**/*.{ts,tsx}"],
    rules: { "no-restricted-syntax": ["error", { selector: "DebuggerStatement", message: "no debugger" }] },
  },
];\n`,
  "expected a no-restricted-syntax report",
);

// (d) the API_BASE_URL import restriction removed
redOn(
  "(d) config without the no-restricted-imports entry",
  `${loadReal}module.exports = real.filter((b) => !(b.rules && b.rules["no-restricted-imports"]));\n`,
  "expected a no-restricted-imports report",
);

// HEL-2132 mutations: each removes or reverts exactly one new piece, so only its own gap's cases go red.
// (e) gap 1: the no-restricted-properties block removed
redOn(
  "(e) config without the VITE_API_BASE_URL no-restricted-properties block",
  `${loadReal}module.exports = real.filter((b) => !(b.rules && b.rules["no-restricted-properties"]));\n`,
  "gap1 dot read: expected a no-restricted-properties report",
);

// (f) gap 2: the httpClient exemption reverted to the old wide form (any argument of any httpClient call)
const WIDE = (X) =>
  `:not(:matches(CallExpression[callee.name='apiUrl'], CallExpression[callee.object.name='httpClient']) > ${X})`;
const wideSelectors = [
  { selector: `Literal[value=/^\\/api(\\/|$)/]${WIDE("Literal")}`, message: "wide" },
  {
    selector: `TemplateLiteral[quasis.0.value.raw=/^\\/api(\\/|$)/]${WIDE("TemplateLiteral")}`,
    message: "wide",
  },
];
redOn(
  "(f) config with the old wide httpClient exemption",
  `${loadReal}module.exports = real.map((b) => {
  const r = b.rules && b.rules["no-restricted-syntax"];
  if (!r) return b;
  const later = r.slice(1).filter((s) => s.selector.includes(":has(> TemplateElement") || s.selector.includes("dashboards"));
  return { ...b, rules: { ...b.rules, "no-restricted-syntax": ["error", ...${JSON.stringify(wideSelectors)}, ...later] } };
});\n`,
  "gap2 second argument: expected a no-restricted-syntax report",
);

// (g) gap 3: the later-template-part selector removed (the quasis.0 selector stays)
redOn(
  "(g) config without the later-template-part selector",
  `${loadReal}module.exports = real.map((b) => {
  const r = b.rules && b.rules["no-restricted-syntax"];
  if (!r) return b;
  return { ...b, rules: { ...b.rules, "no-restricted-syntax": r.filter((s) => !(s.selector || "").includes(":has(> TemplateElement")) } };
});\n`,
  "gap3 interpolation first: expected a no-restricted-syntax report",
);

// (h) HEL-2135: the raw `/api/dashboards/${id}` template selector removed (every other selector stays). Unlike redOn's single
// substring, this compares the FULL set of failing case names with the cases that selector exists for, so a mutation that
// also broke an unrelated case, or a selector that stopped covering one of them, is caught.
const DASHBOARDS_CASES = [
  "dashboards template as apiUrl argument",
  "dashboards template as httpClient.get argument",
  "dashboards template as httpClient.patch argument",
  "dashboards template as httpClient.request url",
];
{
  const dir = mkdtempSync(join(tmpdir(), "api-url-guard-selftest-"));
  try {
    const fixture = join(dir, "eslint.config.cjs");
    writeFileSync(
      fixture,
      `${loadReal}module.exports = real.map((b) => {
  const r = b.rules && b.rules["no-restricted-syntax"];
  if (!r) return b;
  return { ...b, rules: { ...b.rules, "no-restricted-syntax": r.filter((s, i) => i === 0 || !(s.selector || "").includes("dashboards")) } };
});\n`,
    );
    const res = run(fixture);
    record(
      "(h) config without the dashboards template selector is rejected",
      res.status !== 0,
      `exit ${res.status}`,
    );
    const failing = res.stderr
      .split("\n")
      .filter((line) => line.startsWith("  - "))
      .map((line) => line.slice(4).split(": expected")[0])
      .sort();
    record(
      "(h) fails exactly the dashboards template cases",
      JSON.stringify(failing) === JSON.stringify([...DASHBOARDS_CASES].sort()),
      `got ${JSON.stringify(failing)}`,
    );
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

if (failed > 0) process.exit(1);
process.stdout.write("check-api-url-guard selftest: OK\n");
