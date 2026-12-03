#!/usr/bin/env node
// Self-test for scripts/check-openspec-hygiene.mjs (design.md D12). Spawns the
// real script as a subprocess against small fixture git repositories built
// under os.tmpdir() -- never inside this repository -- and asserts on the
// script's stdout/stderr TEXT, never on exit code alone (D9: a crash and a
// real report both exit 1 from that script, indistinguishable by exit code).
//
// Not a jest test: D12 gives three measured reasons (openspec is a global
// binary absent from package.json; jest.config.cjs's testPathIgnorePatterns
// unanchored-substring-excludes everything under .claude/worktrees/, which is
// exactly where the executor/evaluator/skeptic verify; .test.mjs does not
// match testMatch anyway).
//
// Wired into package.json as `check:openspec:selftest` and into
// .husky/pre-commit after `check:openspec`.

import { rmSync } from "node:fs";
import { counts, fixtures } from "./check-openspec-hygiene-selftest/harness.mjs";
import {
  caseEscaped,
  caseFreshUntracked,
  caseInFlight,
  caseRebaseDoesNotReset,
  caseStaleTracked,
  caseStaleUntracked,
} from "./check-openspec-hygiene-selftest/history-cases.mjs";
import {
  caseCorruptRef,
  caseInvalidThreshold,
  caseLeftoverHandoff,
  caseNoArchiveDir,
  caseNoBaseRef,
  caseNoCompleteChange,
  caseNonGitDir,
  caseStrayFile,
} from "./check-openspec-hygiene-selftest/degradation-cases.mjs";
import {
  caseCommittableNoTasksDir,
  caseGitignoredOnlyDir,
  caseGitignoredOnlyDirWithoutGit,
} from "./check-openspec-hygiene-selftest/gitignored-cases.mjs";

function main() {
  const start = Date.now();
  console.log("check-openspec-hygiene.selftest: running fixture cases against a real subprocess\n");
  try {
    caseEscaped();
    caseStaleTracked();
    caseStaleUntracked();
    caseRebaseDoesNotReset();
    caseInFlight();
    caseFreshUntracked();
    caseNoBaseRef();
    caseNonGitDir();
    caseCorruptRef();
    caseStrayFile();
    caseLeftoverHandoff();
    caseNoArchiveDir();
    caseNoCompleteChange();
    caseInvalidThreshold();
    caseGitignoredOnlyDir();
    caseCommittableNoTasksDir();
    caseGitignoredOnlyDirWithoutGit();
  } finally {
    for (const dir of fixtures) {
      try {
        rmSync(dir, { recursive: true, force: true });
      } catch {
        // best-effort cleanup; do not mask the real result
      }
    }
  }
  const elapsedMs = Date.now() - start;
  const total = counts.passed + counts.failed;
  console.log(
    `\n${counts.passed} passed, ${counts.failed} failed, ${total} total (${elapsedMs}ms)`,
  );
  if (total === 0) {
    console.error("check-openspec-hygiene.selftest: zero cases ran — treating this as a failure.");
    process.exit(1);
  }
  if (counts.failed > 0) {
    process.exit(1);
  }
}

main();
