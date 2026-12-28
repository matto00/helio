import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

import { gitChildEnv } from "../lib/git-child-env.mjs";
import { assertFails, assertPasses, commit, git, repo, run, stage, tempDir } from "./fixture.mjs";
import { browserTest, spec } from "./sources.mjs";

const CLI = join(dirname(fileURLToPath(import.meta.url)), "..", "check-test-rules.mjs");
const BAD = { "e2e/new.spec.ts": spec(browserTest("no label")) };

test("local: the index is judged against the merge base with origin/main", () => {
  const dir = repo();
  stage(dir, BAD);
  const result = run(dir);
  assertFails(result, "label");
  assert.equal(result.mode, "local");
  assert.equal(result.compared, 1);
});

test("local: a commit of the lane is still part of the change", () => {
  const dir = repo();
  commit(dir, BAD);
  assertFails(run(dir), "label");
});

test("local: an unstaged test file is not judged and is named in a note", () => {
  const dir = repo();
  writeFileSync(join(dir, "loose.test.ts"), "it('x', () => {});\n");
  const result = run(dir);
  assertPasses(result);
  assert.match(result.notes.join("\n"), /loose\.test\.ts/);
});

test("local: no origin/main fails and names the fix", () => {
  const dir = repo();
  git(dir, ["update-ref", "-d", "refs/remotes/origin/main"]);
  assertFails(run(dir), "tree", /git fetch origin main/);
});

function mergeInProgress(laneFiles) {
  const dir = repo();
  commit(dir, { "lane.txt": "l", ...laneFiles });
  git(dir, ["checkout", "-q", "main"]);
  commit(dir, { "e2e/hel1-from-main.spec.ts": spec(browserTest("from main")) });
  git(dir, ["update-ref", "refs/remotes/origin/main", "HEAD"]);
  git(dir, ["checkout", "-q", "lane"]);
  git(dir, ["merge", "--no-commit", "--no-ff", "main"]);
  return dir;
}

test("local: merging main does not blame the lane for main's files", () => {
  assertPasses(run(mergeInProgress({})));
});

test("local: the lane's own file is still judged during a merge of main", () => {
  assertFails(run(mergeInProgress(BAD)), "label");
});

function mergeCommit() {
  const dir = repo();
  commit(dir, BAD);
  git(dir, ["checkout", "-q", "main"]);
  commit(dir, { "other.txt": "o" });
  git(dir, ["merge", "-q", "--no-ff", "-m", "merge", "lane"]);
  return dir;
}

const PR = { GITHUB_ACTIONS: "true", GITHUB_EVENT_NAME: "pull_request" };
const PUSH = { GITHUB_ACTIONS: "true", GITHUB_EVENT_NAME: "push" };

test("CI pull request: the merge commit is judged against its first parent", () => {
  const result = run(mergeCommit(), { env: PR });
  assertFails(result, "label");
  assert.equal(result.mode, "ci-pull-request");
});

test("CI pull request: a HEAD that is not a merge commit fails", () => {
  const dir = repo();
  commit(dir, { "a.txt": "a" });
  assertFails(run(dir, { env: PR }), "tree", /merge commit/);
});

test("CI push to main: the commit is judged against its parent", () => {
  const dir = repo();
  commit(dir, BAD);
  const result = run(dir, { env: PUSH });
  assertFails(result, "label");
  assert.equal(result.mode, "ci-push");
});

test("CI: a checkout too shallow to read HEAD^1 fails and names fetch-depth", () => {
  const dir = repo();
  commit(dir, BAD);
  const clone = join(tempDir(), "shallow");
  git(dir, ["clone", "-q", "--depth", "1", `file://${dir}`, clone]);
  assertFails(run(clone, { env: PUSH }), "tree", /fetch-depth: 2/);
});

test("by hand: --base and --head compare two commits", () => {
  const dir = repo();
  const base = git(dir, ["rev-parse", "HEAD"]);
  const head = commit(dir, BAD);
  const result = run(dir, { base, head });
  assertFails(result, "label");
  assert.equal(result.mode, "two-commits");
});

test("by hand: a ref that can't be read fails, and so does half a pair", () => {
  const dir = repo();
  assertFails(run(dir, { base: "nope", head: "HEAD" }), "tree", /nope/);
  assertFails(run(dir, { base: "HEAD" }), "tree", /--head/);
});

test("an empty diff between two readable trees passes and says so", () => {
  const result = run(repo());
  assertPasses(result);
  assert.match(result.notes.join("\n"), /no file differs/);
});

test("GITHUB_ACTIONS in the parent process does not change a local case", () => {
  const saved = process.env.GITHUB_ACTIONS;
  process.env.GITHUB_ACTIONS = "true";
  try {
    const dir = repo();
    stage(dir, BAD);
    assert.equal(run(dir).mode, "local");
  } finally {
    if (saved === undefined) delete process.env.GITHUB_ACTIONS;
    else process.env.GITHUB_ACTIONS = saved;
  }
});

test("linked worktree under a hook's GIT_DIR and GIT_INDEX_FILE: the CLI judges that index", () => {
  const dir = repo();
  git(dir, ["checkout", "-q", "main"]);
  const worktree = join(tempDir(), "wt");
  git(dir, ["worktree", "add", "-q", worktree, "lane"]);
  stage(worktree, BAD);
  const gitDir = git(worktree, ["rev-parse", "--absolute-git-dir"]);
  const env = gitChildEnv({ GIT_DIR: gitDir, GIT_INDEX_FILE: join(gitDir, "index") });
  let output = "";
  let status = 0;
  try {
    execFileSync(process.execPath, [CLI], {
      cwd: worktree,
      env,
      stdio: ["ignore", "pipe", "pipe"],
    });
  } catch (error) {
    status = error.status;
    output = `${error.stdout}${error.stderr}`;
  }
  assert.equal(status, 1);
  assert.match(output, /e2e\/new\.spec\.ts/);
  assert.equal(git(dir, ["rev-parse", "--is-bare-repository"]), "false");
});
