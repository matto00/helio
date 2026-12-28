#!/usr/bin/env node
// Self-test for check-npm-lock.mjs, on tiny fixtures outside the repo. No network.
// If the override cases go red after an npm upgrade, the new npm no longer reports the
// mismatch: replace or remove the check.

import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const check = join(dirname(fileURLToPath(import.meta.url)), "check-npm-lock.mjs");
const tmp = mkdtempSync(join(tmpdir(), "check-npm-lock-"));

// `parent` asks for child ^1; the lock nests child 1.0.0 under it and leaves the top-level
// slot free. A dev dependency, so that omitting dev packages would hide it.
function writeFixture(root, overrides) {
  const manifest = { name: "fixture", version: "1.0.0", devDependencies: { parent: "1.0.0" } };
  const lock = {
    name: "fixture",
    version: "1.0.0",
    lockfileVersion: 3,
    requires: true,
    packages: {
      "": manifest,
      "node_modules/parent": { version: "1.0.0", dev: true, dependencies: { child: "^1.0.0" } },
      "node_modules/parent/node_modules/child": { version: "1.0.0", dev: true },
    },
  };
  mkdirSync(root, { recursive: true });
  writeFileSync(join(root, "package.json"), JSON.stringify({ ...manifest, overrides }));
  writeFileSync(join(root, "package-lock.json"), JSON.stringify(lock));
}

function repo(name, change = () => {}) {
  const root = join(tmp, name);
  for (const directory of ["", "frontend", "helio-mcp"]) writeFixture(join(root, directory));
  change(root);
  return root;
}

let failed = 0;
function expect(name, root, status, substrings, env = {}) {
  const run = spawnSync(process.execPath, [check, root], {
    encoding: "utf8",
    env: { ...process.env, ...env },
  });
  const output = run.stdout + run.stderr;
  const ok = run.status === status && substrings.every((s) => output.includes(s));
  console.log(`${ok ? "PASS" : "FAIL"} ${name}${ok ? "" : ` -- exit ${run.status}\n${output}`}`);
  if (!ok) failed++;
}

try {
  const agreeing = repo("agreeing");
  const ignored = repo("ignored", (root) =>
    writeFixture(join(root, "frontend"), { parent: { child: "^2.0.0" } }),
  );
  const corrupt = repo("corrupt", (root) =>
    writeFileSync(join(root, "helio-mcp", "package-lock.json"), "{ not json"),
  );
  const mismatch = ["frontend/: invalid: child@1.0.0 "];

  expect("agreement passes", agreeing, 0, ["OK", "./, frontend/, helio-mcp/"]);
  expect("ignored override fails", ignored, 1, mismatch);
  expect("ignored override fails in a hostile environment", ignored, 1, mismatch, {
    NODE_ENV: "production",
    npm_config_depth: "0",
    npm_config_link: "true",
  });
  expect("unreadable lock file fails", corrupt, 1, [
    "helio-mcp/: npm exited 1: This command requires an existing lockfile",
  ]);
  expect("missing npm fails", agreeing, 1, ["could not run npm: spawnSync npm ENOENT"], {
    PATH: tmp,
  });
} finally {
  rmSync(tmp, { recursive: true, force: true });
}

if (failed > 0) {
  console.error(`check-npm-lock.selftest: ${failed} case(s) FAILED`);
  process.exit(1);
}
console.log("check-npm-lock.selftest: all cases passed");
