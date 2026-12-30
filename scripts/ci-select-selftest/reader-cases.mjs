// What the two file readers may open: `workingTree` (browser-test files only) and the drift finder's `repoTree`
// (tracked test files only). Every file here is made up, in a temporary folder.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { gitChildEnv } from "../lib/git-child-env.mjs";
import { workingTree } from "../ci-select/inputs.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { driftProblems, repoTree } from "./drift.mjs";

const MADE_UP = "made up content";

function inTempRepo(fn) {
  const dir = mkdtempSync(join(tmpdir(), "ci-select-reader-"));
  const write = (path, text = MADE_UP) => {
    mkdirSync(join(dir, dirname(path)), { recursive: true });
    writeFileSync(join(dir, path), text);
  };
  const link = (target, path) => {
    mkdirSync(join(dir, dirname(path)), { recursive: true });
    symlinkSync(join(dir, target), join(dir, path));
  };
  try {
    write("playwright.config.ts");
    write("e2e/a.spec.ts");
    write("outside/plain.ts");
    return fn({ dir, write, link });
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const git = (cwd, ...args) => execFileSync("git", args, { cwd, env: gitChildEnv(), stdio: "pipe" });

export function readerTests() {
  test("reader: a browser-test file and the config are read", () =>
    inTempRepo(({ dir }) => {
      const tree = workingTree(dir);
      assert.equal(tree.read("e2e/a.spec.ts"), MADE_UP);
      assert.equal(tree.read("playwright.config.ts"), MADE_UP);
    }));

  test("reader: a name that climbs out of e2e/ with `..` is refused", () =>
    inTempRepo(({ dir }) => {
      const tree = workingTree(dir);
      for (const path of ["e2e/../outside/plain.ts", "e2e/support/../../outside/plain.ts"])
        assert.throws(() => tree.read(path), /refusing to read/, path);
    }));

  test("reader: a symlinked file that leads out of e2e/ is refused", () =>
    inTempRepo(({ dir, link }) => {
      link("outside/plain.ts", "e2e/support/linked.ts");
      assert.throws(() => workingTree(dir).read("e2e/support/linked.ts"), /refusing to read/);
    }));

  test("reader: a symlinked folder is neither walked nor read through", () =>
    inTempRepo(({ dir, link }) => {
      link("outside", "e2e/linked");
      const tree = workingTree(dir);
      assert.deepEqual(
        tree.files.filter((f) => f.startsWith("e2e/linked/")),
        [],
      );
      assert.throws(() => tree.read("e2e/linked/plain.ts"), /refusing to read/);
    }));

  test("reader: an env file is refused by its name, an example is not", () =>
    inTempRepo(({ dir, write, link }) => {
      const names = ["e2e/.env", "e2e/support/.env.local", "e2e/fixtures/made-up.env"];
      for (const path of names) write(path);
      write("e2e/.env.example");
      write("e2e/support/.env.inside");
      link("e2e/support/.env.inside", "e2e/support/alias.ts");
      const tree = workingTree(dir);
      for (const path of [...names, "e2e/support/alias.ts"])
        assert.throws(() => tree.read(path), /refusing to read/, path);
      assert.equal(tree.read("e2e/.env.example"), MADE_UP);
    }));

  test("reader: the drift finder opens only the tracked test files", () =>
    inTempRepo(({ dir, write, link }) => {
      const spec = "frontend/src/a.test.ts";
      write(spec, 'read("../../outside/plain.ts");');
      write("frontend/src/untracked.test.ts");
      write("frontend/src/test/.env.ts");
      link("outside/plain.ts", "frontend/src/linked.test.ts");
      git(dir, "init", "-q");
      git(dir, "add", spec, "frontend/src/linked.test.ts", "frontend/src/test/.env.ts", "outside");
      const tree = repoTree(dir);
      assert.equal(tree.read(spec).length > 0, true);
      for (const path of [
        "outside/plain.ts",
        "frontend/src/untracked.test.ts",
        "frontend/src/linked.test.ts",
        "frontend/src/test/.env.ts",
        "frontend/src/../../outside/plain.ts",
      ])
        assert.throws(() => tree.read(path), /refusing to read/, path);
    }));

  test("reader: a path a test names is only looked up, never opened", () => {
    const opened = [];
    const tree = {
      tracked: ["frontend/src/a.test.ts", "backend/named.json"],
      read: (path) => (opened.push(path), 'load("../../backend/named.json")'),
    };
    const problems = driftProblems(tree, () => [], []);
    assert.equal(problems.length, 1);
    assert.deepEqual(opened, ["frontend/src/a.test.ts"]);
  });
}
