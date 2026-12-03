// Shared fixture helpers and counters for check-openspec-hygiene.selftest.mjs (moved verbatim from
// the entry; the pass/fail counters became one exported object because ES module bindings cannot be
// assigned from another module, and the script path is recomputed one directory deeper).
import { execFileSync, spawnSync } from "node:child_process";
import { mkdtempSync, mkdirSync, writeFileSync, utimesSync, readdirSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { gitChildEnv, nonGitChildEnv } from "../lib/git-child-env.mjs";

export const scriptPath = join(
  dirname(fileURLToPath(import.meta.url)),
  "..",
  "check-openspec-hygiene.mjs",
);
export const OPENSPEC_ENV = { OPENSPEC_TELEMETRY: "0", DO_NOT_TRACK: "1" };
// Pin the fixture git identity so the self-test cannot depend on the
// developer's global git config (task 2.2) -- this repo uses a repo-local
// identity, so a contributor with no global identity, or `commit.gpgsign=true`,
// would otherwise have EVERY commit in this repo blocked by this gate.
export const GIT_IDENTITY = [
  "-c",
  "user.name=Selftest Fixture",
  "-c",
  "user.email=selftest@example.invalid",
  "-c",
  "commit.gpgsign=false",
];
export const DAY = 24 * 60 * 60;

// Repo-locating env vars git sets ABSOLUTE for hook subprocesses running
// during a commit made from a `git worktree` checkout -- GIT_DIR wins over
// `cwd`-based repository discovery unconditionally, regardless of `cwd`.
// Child `git` gets an explicit minimal environment (allowlist, not denylist)
// so `cwd: repoDir` is authoritative and no ambient variable can redirect a
// fixture command onto the real repository. The mechanism, the incident it
// caused, and why the original denylist was the wrong shape are documented in
// scripts/lib/git-child-env.mjs. See HEL-805.
//
// Cases that deliberately backdate a COMMIT (2.7, 2.9) pass their own
// GIT_AUTHOR_DATE/GIT_COMMITTER_DATE via `extra`, which is applied AFTER the
// allowlist, so an intentional value still wins. (2.8 backdates filesystem
// mtimes via backdateRecursive instead of a commit and never passes `extra`.)

export const counts = { passed: 0, failed: 0 };
export const fixtures = [];

export function record(name, ok, detail) {
  if (ok) {
    counts.passed++;
    console.log(`  PASS  ${name}`);
  } else {
    counts.failed++;
    console.log(`  FAIL  ${name}`);
    if (detail) console.log(`        ${detail.split("\n").join("\n        ")}`);
  }
}

export function git(repoDir, args, env = {}) {
  return execFileSync("git", args, {
    cwd: repoDir,
    encoding: "utf8",
    env: gitChildEnv(env),
    stdio: ["ignore", "pipe", "pipe"],
  });
}

export function commitAll(repoDir, message, dateEnv = {}) {
  git(repoDir, ["add", "-A"]);
  git(repoDir, [...GIT_IDENTITY, "commit", "-q", "-m", message], dateEnv);
}

export function amendNow(repoDir) {
  // Preserves the existing author date, resets committer date to now --
  // the same shape a real rebase leaves behind (measured probe, design.md D5).
  git(repoDir, [...GIT_IDENTITY, "commit", "--amend", "-q", "--no-edit"]);
}

export function writeChange(repoDir, name, { checked = 2, total = 2 } = {}) {
  const dir = join(repoDir, "openspec/changes", name);
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, "proposal.md"), "## Why\ntest\n\n## What Changes\ntest\n");
  const lines = ["## 1. Work"];
  for (let i = 1; i <= total; i++) {
    lines.push(`- [${i <= checked ? "x" : " "}] 1.${i} task ${i}`);
  }
  writeFileSync(join(dir, "tasks.md"), lines.join("\n") + "\n");
  return dir;
}

export function ensureArchiveDir(repoDir) {
  mkdirSync(join(repoDir, "openspec/changes/archive"), { recursive: true });
}

export function seedMain(repoDir) {
  writeFileSync(join(repoDir, "README.md"), "seed\n");
  commitAll(repoDir, "seed main");
}

export function backdateRecursive(path, epochSeconds) {
  const st = statSync(path);
  utimesSync(path, epochSeconds, epochSeconds);
  if (st.isDirectory()) {
    for (const entry of readdirSync(path)) backdateRecursive(join(path, entry), epochSeconds);
  }
}

export function makeRepo(prefix = "openspec-hygiene-selftest-") {
  const dir = mkdtempSync(join(tmpdir(), prefix));
  fixtures.push(dir);
  git(dir, ["init", "-q", "-b", "main"]);
  return dir;
}

export function makePlainDir(prefix = "openspec-hygiene-selftest-nogit-") {
  const dir = mkdtempSync(join(tmpdir(), prefix));
  fixtures.push(dir);
  return dir;
}

export function runScript(targetDir, env = {}) {
  // spawnSync (not execFileSync) -- execFileSync only returns stdout on a
  // zero-exit run and discards stderr entirely on that path, which would
  // silently hide every stderr notice this script emits on its exit-0
  // (exempt) path. spawnSync always returns both regardless of exit code.
  const res = spawnSync("node", [scriptPath, targetDir], {
    encoding: "utf8",
    // The script under test is our own node script, not `git` -- it needs the
    // ambient node/npm environment, so a strict allowlist would be wrong here.
    // Strip the GIT_* namespace by prefix instead, so it cannot inherit a
    // GIT_DIR that would point it at the real repo rather than `targetDir`.
    env: nonGitChildEnv({ ...OPENSPEC_ENV, ...env }),
    stdio: ["ignore", "pipe", "pipe"],
  });
  return { status: res.status, stdout: res.stdout ?? "", stderr: res.stderr ?? "" };
}

export function evidence(res) {
  return `status=${res.status}\nstdout=${res.stdout}\nstderr=${res.stderr}`;
}
