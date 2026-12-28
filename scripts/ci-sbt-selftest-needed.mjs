#!/usr/bin/env node
// HEL-2298: must this CI run run the sbt hang-diagnostics self-test (`npm run selftest:ci-sbt`)? Writes `run=true` or
// `run=false` to GITHUB_OUTPUT. `false` ONLY for a pull request whose changed files were read, are not empty, and hold
// none of COVERED. Every other event and every doubt answers `true`.
//
// The changed files are `git diff` between the PR merge commit's first parent (the base tip) and HEAD, so the checkout
// needs `fetch-depth: 2`. It runs in `backend-compile`, which also runs when `main` reuses a PR's result, so every push
// to `main` runs the self-test (docs/ci-main-reuse.md).
import { execFileSync } from "node:child_process";
import { appendFileSync, realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";

// A path ending in `/` covers everything under it. ci-sbt-selftest-needed.selftest.mjs fails when the self-test starts
// or sources a script that is not listed here.
export const COVERED = [
  "scripts/ci-sbt.sh",
  "scripts/ci-sbt.selftest.mjs",
  "scripts/ci-sbt-selftest/",
  "scripts/lib/ci-sbt-diag.sh",
  "scripts/e2e-backend.sh",
  "scripts/ci-sbt-selftest-needed.mjs",
  "package.json",
  ".github/workflows/ci.yml",
];

export const isCovered = (path) =>
  COVERED.some((c) => (c.endsWith("/") ? path.startsWith(c) : path === c));

function changedFiles(cwd) {
  return execFileSync("git", ["diff", "--no-renames", "--name-only", "-z", "HEAD^1", "HEAD"], {
    cwd,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
    maxBuffer: 64 * 1024 * 1024,
  })
    .split("\0")
    .filter(Boolean);
}

export function decide({ eventName, cwd }) {
  if (eventName !== "pull_request") return { run: true, why: `event is ${eventName || "unknown"}` };
  let files;
  try {
    files = changedFiles(cwd);
  } catch (e) {
    const first = String(e.stderr || e.message).split("\n")[0];
    return { run: true, why: `the changed files could not be read (${first})` };
  }
  if (files.length === 0) return { run: true, why: "the list of changed files is empty" };
  const hit = files.find(isCovered);
  return hit
    ? { run: true, why: `the pull request changes ${hit}` }
    : { run: false, why: `none of the ${files.length} changed files is covered by the self-test` };
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  const { run, why } = decide({ eventName: process.env.GITHUB_EVENT_NAME, cwd: process.cwd() });
  console.log(`ci-sbt-selftest-needed: run=${run} -- ${why}`);
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, `run=${run}\n`);
}
