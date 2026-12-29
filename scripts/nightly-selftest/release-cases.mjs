// The release check (scripts/release/require-nightly.mjs), run as cut-release.sh runs it: in a throwaway repository,
// with a fake `gh` first on PATH.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  chmodSync,
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { at } from "./subject.mjs";

const COPIED = [
  "scripts/release/cut-release.sh",
  "scripts/release/require-nightly.mjs",
  "scripts/nightly/results.mjs",
];
const GH = `#!/usr/bin/env node
const { readFileSync } = require("node:fs");
const fixtures = JSON.parse(readFileSync(process.env.FAKE_GH, "utf8"));
if (fixtures.fail) process.exit(1);
const path = process.argv[3];
if (path.includes("/jobs")) console.log(JSON.stringify({ jobs: fixtures.jobs[/runs\\/(\\d+)/.exec(path)[1]] }));
else console.log(JSON.stringify({ total_count: fixtures.runs.length, workflow_runs: fixtures.runs }));
`;

const WORKFLOW = ".github/workflows/e2e-slow.yml";

/** A repository with `origin/main`, holding the scripts and a workflow: two made-up lines unless `workflow` is given. */
function repository({ old = false, workflow } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "nightly-release-"));
  const work = join(dir, "work");
  const git = (...args) =>
    execFileSync("git", ["-C", work, ...args], {
      encoding: "utf8",
      env: { PATH: process.env.PATH, HOME: dir, GIT_CONFIG_NOSYSTEM: "1" },
    }).trim();
  mkdirSync(work, { recursive: true });
  git("init", "-q", "-b", "main");
  for (const path of COPIED) {
    mkdirSync(join(work, path, ".."), { recursive: true });
    copyFileSync(at(path), join(work, path));
  }
  mkdirSync(join(work, ".github/workflows"), { recursive: true });
  writeFileSync(
    join(work, WORKFLOW),
    workflow ?? (old ? "jobs:\n  e2e-slow:\n" : "jobs:\n  nightly-result:\n"),
  );
  mkdirSync(join(work, "frontend"));
  git("add", "-A");
  git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "HEL-1 first");
  execFileSync("git", ["clone", "-q", "--bare", work, join(dir, "origin.git")]);
  git("remote", "add", "origin", join(dir, "origin.git"));
  git("fetch", "-q", "origin");
  mkdirSync(join(dir, "bin"));
  writeFileSync(join(dir, "bin/gh"), GH);
  chmodSync(join(dir, "bin/gh"), 0o755);
  mkdirSync(join(dir, "tmp"));
  return { dir, work, sha: git("rev-parse", "HEAD"), git };
}

const RESULT = { green: "success", red: "failure", skipped: "skipped" };

function fixtures(sha, state) {
  if (state === "unreadable") return { fail: true };
  if (state === "none") return { runs: [], jobs: {} };
  return {
    runs: [
      {
        id: 7,
        head_sha: sha,
        head_branch: "main",
        event: "schedule",
        status: state === "running" ? "in_progress" : "completed",
        created_at: "2026-12-28T03:37:00Z",
      },
    ],
    jobs: { 7: state === "running" ? [] : [{ name: "nightly-result", conclusion: RESULT[state] }] },
  };
}

/** `from` is the folder of the repository the script is started in. */
function ask(state, { override, old = false, script = "check", from = ".", workflow } = {}) {
  const repo = repository({ old, workflow });
  const file = join(repo.dir, "gh.json");
  writeFileSync(file, JSON.stringify(fixtures(repo.sha, state)));
  const env = {
    PATH: `${join(repo.dir, "bin")}:${process.env.PATH}`,
    HOME: repo.dir,
    TMPDIR: join(repo.dir, "tmp"),
    FAKE_GH: file,
    DRY_RUN: "1",
    ...(override === undefined ? {} : { SKIP_NIGHTLY_CHECK: override }),
  };
  const [command, args] =
    script === "check"
      ? ["node", [join(repo.work, "scripts/release/require-nightly.mjs"), repo.sha]]
      : ["bash", [join(repo.work, "scripts/release/cut-release.sh"), "0.1"]];
  const cwd = join(repo.work, from);
  const done = spawnSync(command, args, { cwd, env, encoding: "utf8" });
  const out = {
    code: done.status,
    text: done.stdout + done.stderr,
    sha: repo.sha,
    left: readdirSync(join(repo.dir, "tmp")),
    refs: repo.git("ls-remote", "origin"),
  };
  rmSync(repo.dir, { recursive: true, force: true });
  return out;
}

export function releaseTests() {
  test("release: a green result goes on and prints the run", () => {
    const out = ask("green");
    assert.equal(out.code, 0, out.text);
    assert.match(out.text, /actions\/runs\/7|runs\/7/);
  });
  for (const state of ["red", "running", "skipped", "none", "unreadable"]) {
    test(`release: ${state} refuses, naming the commit, the command and the override`, () => {
      const out = ask(state);
      assert.equal(out.code, 1, out.text);
      assert.ok(out.text.includes(out.sha));
      assert.match(out.text, /gh workflow run e2e-slow\.yml --ref main/);
      assert.match(out.text, /\(about 20 minutes, longer when runners are busy\)/);
      assert.match(out.text, /SKIP_NIGHTLY_CHECK/);
    });
  }
  test("release: a commit from before the result job is not refused", () => {
    const out = ask("none", { old: true });
    assert.equal(out.code, 0, out.text);
    assert.match(out.text, /older than this check/);
  });
  test("release: the override goes on and prints the reason, the commit and what was missing", () => {
    for (const state of ["red", "unreadable"]) {
      const out = ask(state, { override: "urgent fix for sign-in" });
      assert.equal(out.code, 0, out.text);
      assert.ok(
        out.text.includes(
          `SKIPPED: nightly browser checks for ${out.sha}. Reason: urgent fix for sign-in`,
        ),
      );
      assert.match(out.text, state === "red" ? /red/ : /could not be read/);
    }
  });
  test("release: an empty or blank override refuses, green or not", () => {
    for (const [state, override] of [
      ["red", ""],
      ["green", "   "],
    ]) {
      const out = ask(state, { override });
      assert.equal(out.code, 1, out.text);
      assert.match(out.text, /needs a reason/);
    }
  });
  test("release: cut-release.sh DRY_RUN prints the plan, then refuses and leaves nothing", () => {
    const out = ask("red", { script: "cut" });
    assert.equal(out.code, 1, out.text);
    assert.ok(out.text.indexOf("mode:") < out.text.indexOf("gh workflow run"), out.text);
    assert.ok(!out.text.includes("would push"), out.text);
    assert.deepEqual(out.left, []);
    assert.ok(!out.refs.includes("release/"));
  });
  test("release: started in a subfolder, a commit without a green result is still refused", () => {
    for (const script of ["check", "cut"]) {
      for (const from of ["scripts/release", "frontend"]) {
        const out = ask("none", { script, from });
        assert.equal(out.code, 1, `${script} from ${from}: ${out.text}`);
        assert.ok(!out.text.includes("older than this check"), out.text);
      }
    }
  });
  test("release: the real workflow file counts as having the result job", () => {
    const real = readFileSync(at(WORKFLOW), "utf8");
    const out = ask("none", { workflow: real });
    assert.equal(out.code, 1, out.text);
  });
  test("release: a comment after the job's name does not switch the check off", () => {
    const real = readFileSync(at(WORKFLOW), "utf8");
    const edited = real.replace("\n  nightly-result:\n", "\n  nightly-result: # the result\n");
    assert.notEqual(edited, real);
    const out = ask("none", { workflow: edited });
    assert.equal(out.code, 1, out.text);
  });
  test("release: cut-release.sh DRY_RUN goes on when green", () => {
    const out = ask("green", { script: "cut" });
    assert.equal(out.code, 0, out.text);
    assert.match(out.text, /would push/);
  });
}
