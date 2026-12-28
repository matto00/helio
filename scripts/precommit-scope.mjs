#!/usr/bin/env node
// HEL-2298: what does the commit being made change? Prints `reports-only` when every path that differs between the
// commit's index and HEAD is a report file under openspec/changes/, and `full` in every other case, including any doubt
// or error. `.husky/pre-commit` skips the code checks on the exact word `reports-only` and on nothing else.
//
// It reads git's own hook environment (GIT_INDEX_FILE, GIT_DIR) on purpose: with `commit -a` and a partial commit the
// index being committed is a temporary one. `--no-renames` lists both sides of a rename, so a file moved out of (or
// into) openspec/changes/ counts its path outside the folder.
//
// An amend looks like any other commit to a pre-commit hook: HEAD is the commit being replaced, so amending a code
// commit with a report prints `reports-only`. Accepted (design D7): HEAD's code passed the hook when it was committed,
// and CI runs everything.
import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";

const REPORT_PATH =
  /^openspec\/changes\/(?:.*\/)?[^/]+\.(?:md|txt|json|jsonl|yaml|yml|csv|tsv|log|png|diff|patch)$/s;

function git(args) {
  return execFileSync("git", args, {
    encoding: "utf8",
    stdio: ["ignore", "pipe", "ignore"],
    maxBuffer: 64 * 1024 * 1024,
  });
}

function scope() {
  if (existsSync(git(["rev-parse", "--git-path", "MERGE_HEAD"]).replace(/\n$/, ""))) return "full";
  const paths = git([
    "diff",
    "--cached",
    "--name-only",
    "--no-renames",
    "--no-relative",
    "--ignore-submodules=none",
    "-z",
    "HEAD",
  ])
    .split("\0")
    .filter(Boolean);
  return paths.length > 0 && paths.every((p) => REPORT_PATH.test(p)) ? "reports-only" : "full";
}

let answer = "full";
try {
  answer = scope();
} catch {
  // Any failure (no HEAD yet, not a repository, git missing) runs every check.
}
process.stdout.write(`${answer}\n`);
