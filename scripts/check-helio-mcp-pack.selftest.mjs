#!/usr/bin/env node
// HEL-1561: selftest for check-helio-mcp-pack.mjs. The good list must pass; each mutation must be rejected.

import assert from "node:assert/strict";
import { classifyPackPaths, packedPaths } from "./check-helio-mcp-pack.mjs";

const GOOD = [
  "package.json",
  "README.md",
  "LICENSE",
  "dist/index.js",
  "dist/tools/read.js",
  "dist/oauth/store.js",
];

const ok = classifyPackPaths(GOOD);
assert.deepEqual(ok, { rejected: [], missing: [] }, "the good list passes");

const MUTANTS = [
  "src/config.ts",
  ".env",
  "dist/.env",
  "dist/config.test.js",
  "dist/__golden__/context.js",
  "dist/testing/harness.js",
  "dist/index.js.map",
  "dist/contextBudgetFixture.js",
  "dist/index.d.ts",
  "scripts/verify.ts",
  "e2e/sleeper-rebuild.ts",
  "tsconfig.json",
  "package-lock.json",
  "Dockerfile",
];
for (const bad of MUTANTS) {
  const r = classifyPackPaths([...GOOD, bad]);
  assert.deepEqual(r.rejected, [bad], `${bad} must be rejected`);
}

for (const required of ["package.json", "README.md", "LICENSE", "dist/index.js"]) {
  const r = classifyPackPaths(GOOD.filter((p) => p !== required));
  assert.deepEqual(r.missing, [required], `a tarball without ${required} must fail`);
}

assert.deepEqual(packedPaths('[{"files":[{"path":"a"},{"path":"b"}]}]'), ["a", "b"]);
assert.throws(() => packedPaths("[]"));

console.log("check-helio-mcp-pack selftest: OK");
