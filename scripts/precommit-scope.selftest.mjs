#!/usr/bin/env node
// Selftest for scripts/precommit-scope.mjs and the part of .husky/pre-commit it decides. Every case is a real
// `git commit` in a throwaway repository, so the script sees the environment git gives a hook (partial commits and
// linked worktrees included). `gitChildEnv` keeps a surrounding hook's GIT_DIR away from the fixtures.
import { execFileSync, spawnSync } from "node:child_process";
import {
  chmodSync,
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { gitChildEnv } from "./lib/git-child-env.mjs";

const scripts = dirname(fileURLToPath(import.meta.url));
const root = join(scripts, "..");
const scopeScript = join(scripts, "precommit-scope.mjs");
const realHook = join(root, ".husky/pre-commit");
const tmp = mkdtempSync(join(tmpdir(), "precommit-scope-"));
const answerFile = join(tmp, "answer");
const env = gitChildEnv({
  GIT_CONFIG_GLOBAL: "/dev/null",
  GIT_CONFIG_NOSYSTEM: "1",
  ANSWER: answerFile,
});

let failed = 0;
let total = 0;
const rec = (name, ok, detail = "") => {
  total++;
  if (!ok) failed++;
  process.stdout.write(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}\n`);
};

const git = (cwd, ...args) =>
  execFileSync("git", args, { cwd, env, encoding: "utf8", stdio: "pipe" });
const put = (cwd, path, text = `${path}\n`) => {
  mkdirSync(dirname(join(cwd, path)), { recursive: true });
  writeFileSync(join(cwd, path), text);
};
const R = "openspec/changes/x/report.md";

let count = 0;
/** A repository with one commit and a pre-commit hook that records the scope script's answer. */
function repo(seed = ["src/app.ts", R, "openspec/changes/x/old.md", "docs/note.md"]) {
  const dir = join(tmp, `repo-${count++}`);
  mkdirSync(dir);
  git(dir, "init", "-q", "-b", "main");
  git(dir, "config", "user.name", "t");
  git(dir, "config", "user.email", "t@example.invalid");
  for (const path of seed) put(dir, path);
  git(dir, "add", "-A");
  git(dir, "commit", "-q", "-m", "seed");
  const hook = join(dir, ".git/hooks/pre-commit");
  writeFileSync(hook, `#!/bin/sh\nnode "${scopeScript}" > "$ANSWER"\n`);
  chmodSync(hook, 0o755);
  return dir;
}

/** Commits and returns what the hook's script answered. */
function answer(dir, ...commitArgs) {
  rmSync(answerFile, { force: true });
  git(dir, "commit", "-q", "-m", "c", ...commitArgs);
  return readFileSync(answerFile, "utf8").trim();
}

function expect(name, want, build) {
  try {
    const got = build();
    rec(name, got === want, `answered ${JSON.stringify(got)}, wanted ${want}`);
  } catch (e) {
    rec(name, false, String(e.stderr || e.message));
  }
}

const staged = (dir, ...paths) => {
  for (const path of paths) put(dir, path, `${path} changed\n`);
  git(dir, "add", "-A");
};

try {
  expect("report files only: reports-only", "reports-only", () => {
    const d = repo();
    staged(d, R, "openspec/changes/x/evidence/run.txt", "openspec/changes/y/shot.png");
    staged(d, "openspec/changes/x/.openspec.yaml");
    return answer(d);
  });
  expect("a deleted report: reports-only", "reports-only", () => {
    const d = repo();
    git(d, "rm", "-q", R);
    return answer(d);
  });
  expect("a report renamed inside the folder: reports-only", "reports-only", () => {
    const d = repo();
    git(d, "mv", R, "openspec/changes/x/renamed.md");
    return answer(d);
  });
  expect("mixed commit: full", "full", () => {
    const d = repo();
    staged(d, R, "src/app.ts");
    return answer(d);
  });
  expect("a document outside openspec/changes: full", "full", () => {
    const d = repo();
    staged(d, "openspec/specs/a/spec.md");
    return answer(d);
  });
  expect("renamed out of the folder: full", "full", () => {
    const d = repo();
    git(d, "mv", R, "docs/report.md");
    return answer(d);
  });
  expect("renamed into the folder: full", "full", () => {
    const d = repo();
    git(d, "mv", "docs/note.md", "openspec/changes/x/note.md");
    return answer(d);
  });
  for (const code of ["a.mjs", "a.ts", "A.scala", "run.sh", "no-extension"]) {
    expect(`${code} inside the folder: full`, "full", () => {
      const d = repo();
      staged(d, R, `openspec/changes/x/${code}`);
      return answer(d);
    });
  }
  expect("a deleted code file: full", "full", () => {
    const d = repo();
    staged(d, R);
    git(d, "rm", "-q", "src/app.ts");
    return answer(d);
  });
  expect("nothing staged (--allow-empty): full", "full", () => answer(repo(), "--allow-empty"));
  expect("merge in progress: full", "full", () => {
    const d = repo();
    git(d, "checkout", "-q", "-b", "side");
    staged(d, "openspec/changes/x/side.md");
    answer(d);
    git(d, "checkout", "-q", "main");
    git(d, "merge", "-q", "--no-commit", "--no-ff", "side");
    return answer(d);
  });
  expect("amend of a report commit: reports-only", "reports-only", () => {
    const d = repo();
    staged(d, R);
    answer(d);
    staged(d, "openspec/changes/x/more.md");
    return answer(d, "--amend");
  });
  // Accepted in design D7: HEAD is the commit being replaced.
  expect("amend of a code commit with a report: reports-only", "reports-only", () => {
    const d = repo();
    staged(d, "src/app.ts");
    answer(d);
    staged(d, R);
    return answer(d, "--amend");
  });
  expect("partial commit of a report while code is staged: reports-only", "reports-only", () => {
    const d = repo();
    staged(d, R, "src/app.ts");
    return answer(d, R);
  });
  expect("partial commit of code while a report is staged: full", "full", () => {
    const d = repo();
    staged(d, R, "src/app.ts");
    return answer(d, "src/app.ts");
  });
  expect("commit -a with an unstaged code change: full", "full", () => {
    const d = repo();
    put(d, "src/app.ts", "changed\n");
    put(d, R, "changed\n");
    return answer(d, "-a");
  });

  // A linked worktree: the hook gets an absolute GIT_DIR and GIT_INDEX_FILE, and MERGE_HEAD lives per worktree.
  const main = repo();
  const linked = join(tmp, "linked");
  git(main, "worktree", "add", "-q", "-b", "lane", linked);
  expect("linked worktree, report only: reports-only", "reports-only", () => {
    staged(linked, R);
    return answer(linked);
  });
  expect("linked worktree, mixed: full", "full", () => {
    staged(linked, R, "src/app.ts");
    return answer(linked);
  });
  expect("linked worktree, merge in progress: full", "full", () => {
    staged(main, "openspec/changes/x/from-main.md");
    answer(main);
    git(linked, "merge", "-q", "--no-commit", "--no-ff", "main");
    return answer(linked);
  });

  // Git failures.
  const run = (cwd, extra = {}) =>
    spawnSync(process.execPath, [scopeScript], {
      cwd,
      env: { ...env, ...extra },
      encoding: "utf8",
    }).stdout.trim();
  expect("not a repository: full", "full", () => run(tmp));
  expect("no HEAD commit yet: full", "full", () => {
    const d = join(tmp, "unborn");
    mkdirSync(d);
    git(d, "init", "-q");
    staged(d, R);
    return run(d);
  });
  expect("an unreadable index: full", "full", () => {
    const d = repo();
    staged(d, R);
    const bad = join(tmp, "bad-index");
    writeFileSync(bad, "not an index\n");
    return run(d, { GIT_INDEX_FILE: bad });
  });

  // The real hook, with `npm` replaced by a recorder: which checks does it start for each commit?
  const bin = join(tmp, "bin");
  mkdirSync(bin);
  writeFileSync(join(bin, "npm"), '#!/bin/sh\necho "$*" >> "$NPM_LOG"\n');
  chmodSync(join(bin, "npm"), 0o755);
  const allChecks = readFileSync(realHook, "utf8")
    .split("\n")
    .filter((l) => l.startsWith("npm "))
    .map((l) => l.slice(4));
  const alwaysRun = [
    "run check:repo-integrity",
    "run check:test-rules",
    "run check:spec-structure",
    "run check:openspec",
    "run check:no-credential-leak",
  ];
  const hookRuns = (paths) => {
    const d = repo();
    mkdirSync(join(d, "scripts"));
    copyFileSync(scopeScript, join(d, "scripts/precommit-scope.mjs"));
    git(d, "add", "scripts");
    git(d, "commit", "-q", "-n", "-m", "scope script");
    copyFileSync(realHook, join(d, ".git/hooks/pre-commit"));
    chmodSync(join(d, ".git/hooks/pre-commit"), 0o755);
    staged(d, ...paths);
    const log = join(tmp, `npm-${count}.log`);
    execFileSync("git", ["commit", "-q", "-m", "c"], {
      cwd: d,
      env: { ...env, PATH: `${bin}${delimiter}${env.PATH}`, NPM_LOG: log },
      stdio: "pipe",
    });
    return readFileSync(log, "utf8").trim().split("\n");
  };
  const reports = hookRuns([R]);
  rec(
    "the hook on a report-only commit starts exactly the five always-run checks",
    JSON.stringify(reports) === JSON.stringify(alwaysRun),
    reports.join(", "),
  );
  for (const code of ["src/app.ts", "openspec/changes/x/a.mjs", "scripts/a.sh"]) {
    const ran = hookRuns([R, code]);
    rec(
      `the hook on a commit with ${code} starts every check, jest included`,
      allChecks.includes("test") &&
        ran.length === allChecks.length &&
        allChecks.every((c) => ran.includes(c)),
      `ran ${ran.length} of ${allChecks.length}: ${ran.join(", ")}`,
    );
  }
} finally {
  rmSync(tmp, { recursive: true, force: true });
}

process.stdout.write(`\nprecommit-scope.selftest: ${total - failed} passed, ${failed} failed\n`);
if (failed > 0) process.exit(1);
