#!/usr/bin/env node
// Selftest for scripts/ci-sbt-selftest-needed.mjs: the decision on real git repositories, the CLI's output line, and
// that every script the sbt hang self-test starts or sources is in COVERED.
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { decide, isCovered } from "./ci-sbt-selftest-needed.mjs";
import { gitChildEnv } from "./lib/git-child-env.mjs";

const scripts = dirname(fileURLToPath(import.meta.url));
const root = join(scripts, "..");
let failed = 0;
const rec = (name, ok, detail = "") => {
  if (!ok) failed++;
  process.stdout.write(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}\n`);
};

const tmp = mkdtempSync(join(tmpdir(), "ci-sbt-needed-"));
const env = gitChildEnv({ GIT_CONFIG_GLOBAL: "/dev/null", GIT_CONFIG_NOSYSTEM: "1" });
const git = (cwd, ...args) =>
  execFileSync("git", ["-c", "user.name=t", "-c", "user.email=t@example.invalid", ...args], {
    cwd,
    env,
    stdio: "pipe",
  });
const put = (cwd, path, text) => {
  mkdirSync(dirname(join(cwd, path)), { recursive: true });
  writeFileSync(join(cwd, path), text);
};
/** A repository with a base commit holding `before`, and a second commit made by `change`. */
function repo(name, change, before = { "a.txt": "a\n" }) {
  const dir = join(tmp, name);
  mkdirSync(dir);
  git(dir, "init", "-q", "-b", "main");
  for (const [path, text] of Object.entries(before)) put(dir, path, text);
  git(dir, "add", "-A");
  git(dir, "commit", "-q", "-m", "base");
  change(dir);
  git(dir, "add", "-A");
  git(dir, "commit", "-q", "--allow-empty", "-m", "change");
  return dir;
}

// `decide` runs git with this process's environment; drop any hook's GIT_* so it can only see the fixture.
for (const key of Object.keys(process.env)) if (key.startsWith("GIT_")) delete process.env[key];

try {
  const pr = (dir) => decide({ eventName: "pull_request", cwd: dir });
  const other = repo("other", (d) => put(d, "frontend/x.ts", "x\n"));
  rec("pull request without a covered file: skipped", pr(other).run === false, pr(other).why);
  rec("push to main: runs", decide({ eventName: "push", cwd: other }).run === true);
  rec("unknown event: runs", decide({ eventName: undefined, cwd: other }).run === true);

  for (const path of [
    "scripts/ci-sbt.sh",
    "scripts/ci-sbt.selftest.mjs",
    "scripts/ci-sbt-selftest/deadline.mjs",
    "scripts/lib/ci-sbt-diag.sh",
    "scripts/e2e-backend.sh",
    "scripts/ci-sbt-selftest-needed.mjs",
    "package.json",
    ".github/workflows/ci.yml",
  ]) {
    const dir = repo(`covered-${path.replace(/[^a-z0-9]/gi, "-")}`, (d) => put(d, path, "x\n"));
    rec(`pull request changing ${path}: runs`, pr(dir).run === true, pr(dir).why);
  }

  const moved = repo("moved", (d) => git(d, "mv", "scripts/ci-sbt.sh", "scripts/other.sh"), {
    "scripts/ci-sbt.sh": "#!/bin/sh\necho a long enough body for rename detection\n",
  });
  rec("a covered file renamed away: runs", pr(moved).run === true, pr(moved).why);
  const empty = repo("empty", () => {});
  rec("empty list: runs", pr(empty).run === true && /empty/.test(pr(empty).why), pr(empty).why);
  const shallow = join(tmp, "shallow");
  git(tmp, "clone", "-q", "--depth", "1", `file://${other}`, shallow);
  rec(
    "first parent not fetched (fetch-depth 1): runs",
    pr(shallow).run === true && /could not be read/.test(pr(shallow).why),
    pr(shallow).why,
  );

  const output = join(tmp, "github-output");
  execFileSync(process.execPath, [join(scripts, "ci-sbt-selftest-needed.mjs")], {
    cwd: other,
    env: { ...env, GITHUB_EVENT_NAME: "pull_request", GITHUB_OUTPUT: output },
    stdio: "pipe",
  });
  rec("CLI writes run=false to GITHUB_OUTPUT", readFileSync(output, "utf8") === "run=false\n");
} finally {
  rmSync(tmp, { recursive: true, force: true });
}

// Every script the self-test starts, sources or imports: named in its modules as join(root, "scripts", ...) or a
// relative import, and followed through the shell scripts' `.`/`source` lines.
const selftest = [
  "ci-sbt.selftest.mjs",
  ...readdirSync(join(scripts, "ci-sbt-selftest")).map((f) => `ci-sbt-selftest/${f}`),
];
const reached = new Set();
for (const file of selftest) {
  const text = readFileSync(join(scripts, file), "utf8");
  reached.add(`scripts/${file}`);
  for (const [, args] of text.matchAll(/join\(\s*root,\s*"scripts",\s*((?:"[^"]+",?\s*)+)\)/g))
    reached.add(`scripts/${[...args.matchAll(/"([^"]+)"/g)].map((m) => m[1]).join("/")}`);
  for (const [, spec] of text.matchAll(/from "(\.[^"]+)"/g))
    reached.add(join("scripts", dirname(file), spec));
}
for (const path of reached) {
  if (!path.endsWith(".sh")) continue;
  const text = readFileSync(join(root, path), "utf8");
  for (const [, sourced] of text.matchAll(/^\s*(?:\.|source)\s+"[^\n]*?\/([\w./-]+\.sh)"/gm))
    reached.add(join(dirname(path), sourced));
}
for (const script of ["scripts/ci-sbt.sh", "scripts/e2e-backend.sh", "scripts/lib/ci-sbt-diag.sh"])
  rec(`the scan finds ${script}`, reached.has(script), [...reached].join(", "));
const uncovered = [...reached].filter((p) => !isCovered(p));
rec("every script the self-test reaches is covered", uncovered.length === 0, uncovered.join(", "));

if (failed) {
  process.stdout.write(`${failed} check(s) failed\n`);
  process.exit(1);
}
process.stdout.write("all ci-sbt-selftest-needed checks passed\n");
