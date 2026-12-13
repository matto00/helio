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

if (failed > 0) process.exit(1);
process.stdout.write("check-api-url-guard selftest: OK\n");
