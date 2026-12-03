#!/usr/bin/env node
// HEL-1561: selftest for check-helio-mcp-pack.mjs. The good list must pass; each mutation must be rejected.

import assert from "node:assert/strict";
import { classifyPackPaths, orphanDistPaths, packedPaths } from "./check-helio-mcp-pack.mjs";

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

// HEL-1960: a packed dist/<p>.js with no src/<p>.ts is a leftover of an earlier build
const SOURCES = ["src/index.ts", "src/tools/read.ts", "src/oauth/store.ts"];
assert.deepEqual(orphanDistPaths(GOOD, SOURCES), [], "every packed dist file has a source");
assert.deepEqual(orphanDistPaths([...GOOD, "dist/zzOrphan.js"], SOURCES), ["dist/zzOrphan.js"]);
assert.deepEqual(
  orphanDistPaths([...GOOD, "package/dist/tools/gone.js"], SOURCES),
  ["dist/tools/gone.js"],
  "a nested orphan is found and the package/ prefix is stripped",
);
assert.deepEqual(orphanDistPaths(["package.json", "README.md", "LICENSE"], []), []);

assert.deepEqual(packedPaths('[{"files":[{"path":"a"},{"path":"b"}]}]'), ["a", "b"]);
assert.throws(() => packedPaths("[]"));

console.log("check-helio-mcp-pack selftest: OK");
