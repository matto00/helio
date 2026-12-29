#!/usr/bin/env node
// Fails when a lock file does not satisfy its package.json, `overrides` included (HEL-2314).
// `npm ci` can accept such a tree and then refuse it after an unrelated update, so ask `npm ls`.
// No network and no node_modules needed. Fails on anything it cannot read.
// npm 11 does not report an ignored override: this relies on the npm that CI installs with.
//
// Usage: node check-npm-lock.mjs [repoRoot]

import { spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const DIRECTORIES = [".", "frontend", "helio-mcp"];
// --include: NODE_ENV=production or an `omit` setting would otherwise hide packages.
const NPM_ARGS = [
  "ls",
  "--package-lock-only",
  "--all",
  // --all alone loses to a `depth` setting; `link` would list linked packages only.
  "--depth=Infinity",
  "--no-link",
  "--json",
  "--include=dev",
  "--include=optional",
  "--include=peer",
  "--no-update-notifier",
];

function problemsIn(directory) {
  // Without its own package.json, npm would walk up and check a parent directory instead.
  if (!existsSync(join(directory, "package.json"))) return ["no package.json"];
  const run = spawnSync("npm", NPM_ARGS, {
    cwd: directory,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
  if (run.error) return [`could not run npm: ${run.error.message}`];
  let report;
  try {
    report = JSON.parse(run.stdout);
  } catch {
    return [`npm exited ${run.status} without JSON output: ${run.stderr.trim()}`];
  }
  if (report.problems?.length) return report.problems;
  if (run.status === 0) return [];
  const { summary = "no message", detail = "" } = report.error ?? {};
  return [`npm exited ${run.status}: ${`${summary} ${detail}`.trim()}`];
}

const repoRoot = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
const failures = DIRECTORIES.flatMap((directory) =>
  problemsIn(join(repoRoot, directory)).map((problem) => `${directory}/: ${problem}`),
);
const covered = DIRECTORIES.map((directory) => `${directory}/`).join(", ");

if (failures.length > 0) {
  console.error(`check-npm-lock: FAILED (checked ${covered})\n`);
  for (const failure of failures) console.error(`  - ${failure}`);
  console.error(
    "\nSee the manual triage runbook in docs/dependency-management.md: `npm install` alone does not apply an override.",
  );
  process.exit(1);
}
console.log(`check-npm-lock: OK — package.json and the lock file agree in ${covered}.`);
