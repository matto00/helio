// The inputs and the command line: a temporary git repository stands for the pull request's merge commit. No network.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, renameSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { gitChildEnv } from "../lib/git-child-env.mjs";
import { changedFiles, pullRequest } from "../ci-select/inputs.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";

const CLI = fileURLToPath(new URL("../ci-select.mjs", import.meta.url));

function inTempDir(fn) {
  const dir = mkdtempSync(join(tmpdir(), "ci-select-"));
  try {
    return fn(dir);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

function mergeRepo(dir) {
  const git = (...args) =>
    execFileSync("git", ["-c", "user.name=t", "-c", "user.email=t@example.test", ...args], {
      cwd: dir,
      env: gitChildEnv(),
      stdio: "pipe",
    });
  const write = (path, text) => {
    mkdirSync(dirname(join(dir, path)), { recursive: true });
    writeFileSync(join(dir, path), text);
  };
  git("init", "-q", "-b", "main");
  write("backend/Moved.scala", "object Moved\n".repeat(20));
  write("gone.txt", "x");
  git("add", "-A");
  git("commit", "-qm", "base");
  git("checkout", "-qb", "pr");
  mkdirSync(join(dir, "docs"));
  renameSync(join(dir, "backend/Moved.scala"), join(dir, "docs/moved.md"));
  rmSync(join(dir, "gone.txt"));
  git("add", "-A");
  git("commit", "-qm", "change");
  return { git };
}

const cli = (args, env = {}) =>
  spawnSync(process.execPath, [CLI, ...args], {
    encoding: "utf8",
    env: { PATH: process.env.PATH, ...env },
  });

export function cliTests() {
  test("inputs: a rename counts under both names, a deletion counts", () =>
    inTempDir((dir) => {
      const { git } = mergeRepo(dir);
      assert.throws(() => changedFiles(dir), /two parents/);
      git("checkout", "-q", "main");
      git("merge", "-q", "--no-ff", "-m", "merge", "pr");
      assert.deepEqual(changedFiles(dir).sort(), [
        "backend/Moved.scala",
        "docs/moved.md",
        "gone.txt",
      ]);
    }));

  test("inputs: a failed git read is an error", () =>
    inTempDir((dir) => assert.throws(() => changedFiles(dir))));

  test("inputs: labels and body come from the pull request's own record", async () => {
    const record = { number: 7, labels: [{ name: "browser:home" }], body: null };
    const client = { get: async () => record };
    assert.deepEqual(await pullRequest(client, "7"), { labels: ["browser:home"], body: "" });
    await assert.rejects(pullRequest(client, "8"), /unreadable/);
    await assert.rejects(pullRequest(client, ""), /no pull request number/);
    await assert.rejects(
      pullRequest({ get: async () => Promise.reject(new Error("HTTP 500")) }, "7"),
    );
  });

  test("cli: a push writes every output", () =>
    inTempDir((dir) => {
      const out = join(dir, "out");
      const r = cli(["select"], { CI_EVENT_NAME: "push", GITHUB_OUTPUT: out });
      assert.equal(r.status, 0, r.stderr);
      const written = readFileSync(out, "utf8");
      assert.match(written, /^kind=main$/m);
      assert.match(written, /^part_files=$/m);
    }));

  test("cli: a pull request whose files cannot be read is red and writes nothing", () =>
    inTempDir((dir) => {
      const out = join(dir, "out");
      writeFileSync(out, "");
      const env = { CI_EVENT_NAME: "pull_request", CI_HEAD_REF: "bug/x/HEL-1", GITHUB_OUTPUT: out };
      const r = cli(["select"], { ...env, CI_SELECT_REPO: dir });
      assert.equal(r.status, 1);
      assert.equal(readFileSync(out, "utf8"), "");
    }));

  test("cli: plan prints the outputs for a list of files", () =>
    inTempDir((dir) => {
      const list = join(dir, "files");
      writeFileSync(list, "frontend/src/app/App.tsx\n");
      const r = cli(["plan", "--branch", "task/frontend/x/HEL-1", "--files", list]);
      assert.equal(r.status, 0, r.stderr);
      assert.match(r.stdout, /^frontend=true$/m);
      assert.match(r.stdout, /^backend=false$/m);
    }));

  test("cli: an unknown suite is red and lists the valid forms", () => {
    const r = cli(["plan", "--branch", "task/frontned/x/HEL-1", "--files", CLI]);
    assert.equal(r.status, 1);
    assert.match(r.stderr, /full-test/);
  });

  // `select` runs before any `npm ci`.
  test("cli: nothing select loads imports a package", () => {
    const seen = new Set();
    const queue = [CLI];
    while (queue.length > 0) {
      const file = queue.pop();
      if (seen.has(file)) continue;
      seen.add(file);
      for (const [, name] of readFileSync(file, "utf8").matchAll(
        /^(?:import|export)[^"]*?from "([^"]+)"/gm,
      )) {
        if (name.startsWith(".")) queue.push(join(dirname(file), name));
        else assert.match(name, /^node:/, `${file} imports ${name}`);
      }
    }
    assert.ok(seen.size > 5);
  });
}
