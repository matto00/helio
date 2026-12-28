// Throwaway git repositories for the self-test. Every child git gets `gitChildEnv`, so nothing the hook exports can
// point a fixture command at the real repository (HEL-805).
import { execFileSync } from "node:child_process";
import { cpSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import assert from "node:assert/strict";

import { gitChildEnv } from "../lib/git-child-env.mjs";
import { runCheck } from "../check-test-rules/run.mjs";

export const SETTINGS = {
  browserSecondsPerTicket: 45,
  ciRunnerMinutes: 350,
  browserTestLabels: {
    "@flow": "several pages",
    "@layout": "real sizes",
    "@colour": "colour",
    "@focus": "focus",
    "@browser": "storage",
  },
};

export const RULES_DOC = `# Doc

## Test rules

A ticket adds at most 45 seconds and a run stays under 350 runner minutes.
Labels: \`@flow\`, \`@layout\`, \`@colour\`, \`@focus\`, \`@browser\`.

## Next
`;

const roots = [];
process.on("exit", () => {
  for (const root of roots) rmSync(root, { recursive: true, force: true });
});

export function tempDir() {
  const root = mkdtempSync(join(tmpdir(), "test-rules-"));
  roots.push(root);
  return root;
}

export function git(cwd, args, extra = {}) {
  const config = ["-c", "user.name=t", "-c", "user.email=t@example.invalid"];
  const quiet = ["-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null"];
  return execFileSync("git", [...config, ...quiet, ...args], {
    cwd,
    env: gitChildEnv(extra),
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  }).trim();
}

/** Writes each file, or deletes it when its content is null, and stages everything. */
export function stage(dir, files) {
  for (const [path, content] of Object.entries(files)) {
    if (content === null) {
      rmSync(join(dir, path));
      continue;
    }
    mkdirSync(dirname(join(dir, path)), { recursive: true });
    writeFileSync(join(dir, path), content);
  }
  git(dir, ["add", "-A"]);
}

export function commit(dir, files, message = "c") {
  stage(dir, files);
  git(dir, ["commit", "-q", "--allow-empty", "-m", message]);
  return git(dir, ["rev-parse", "HEAD"]);
}

let template;

/** One committed repository with the settings and the rules, built once: each case copies it, which saves five gits. */
function emptyRepo() {
  if (template) return template;
  template = tempDir();
  git(template, ["init", "-q", "-b", "main"]);
  commit(template, { "test-rules.json": JSON.stringify(SETTINGS), "CONTRIBUTING.md": RULES_DOC });
  git(template, ["update-ref", "refs/remotes/origin/main", "HEAD"]);
  git(template, ["checkout", "-q", "-b", "lane"]);
  return template;
}

/** A repository whose `origin/main` is the base commit, with a lane branch checked out on it. */
export function repo(baseFiles = {}) {
  const dir = tempDir();
  cpSync(emptyRepo(), dir, { recursive: true, preserveTimestamps: true });
  if (Object.keys(baseFiles).length === 0) return dir;
  git(dir, ["checkout", "-q", "main"]);
  commit(dir, baseFiles);
  git(dir, ["update-ref", "refs/remotes/origin/main", "HEAD"]);
  git(dir, ["branch", "-f", "lane"]);
  git(dir, ["checkout", "-q", "lane"]);
  return dir;
}

export function run(dir, { env = {}, base, head } = {}) {
  return runCheck({ cwd: dir, env: gitChildEnv(env), base, head });
}

/** Stage `changes` on top of `baseFiles` and judge them as the commit hook would. */
export function judge(baseFiles, changes) {
  const dir = repo(baseFiles);
  stage(dir, changes);
  return run(dir);
}

export function rulesOf(result) {
  return result.failures.map((f) => f.rule).sort();
}

export function assertPasses(result) {
  assert.deepEqual(
    result.failures.map((f) => `${f.rule}: ${f.message}`),
    [],
  );
  assert.ok(result.baseSha, "a pass must have read a base commit");
}

export function assertFails(result, rule, pattern) {
  const found = result.failures.filter((f) => f.rule === rule);
  assert.ok(found.length > 0, `expected a "${rule}" failure, got [${rulesOf(result).join(", ")}]`);
  const text = found.map((f) => f.message).join("\n");
  if (pattern) assert.match(text, pattern);
}
