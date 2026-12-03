// Degradation, structure-rule and threshold cases (moved verbatim from check-openspec-hygiene.selftest.mjs).
import { mkdirSync, mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import {
  commitAll,
  ensureArchiveDir,
  evidence,
  fixtures,
  git,
  makePlainDir,
  makeRepo,
  record,
  runScript,
  seedMain,
  writeChange,
} from "./harness.mjs";

export function caseNoBaseRef() {
  // Neither `main` nor `origin/main` may resolve, but `git log` must still
  // behave normally (empty success, not a fatal error) so this case isolates
  // "no resolvable base ref" from "unborn repo" (measured probe: a truly
  // unborn HEAD makes `git log -1 -- <path>` fail outright for ANY path,
  // which correctly routes into the D6 "predicate failed -> unknown ->
  // report" branch instead -- not what this case means to exercise). Use a
  // differently-named branch with real history instead of an unborn one.
  const repo = mkdtempSync(join(tmpdir(), "openspec-hygiene-selftest-nobase-"));
  fixtures.push(repo);
  git(repo, ["init", "-q", "-b", "trunk"]);
  ensureArchiveDir(repo);
  seedMain(repo);
  writeChange(repo, "no-base-ref-change");
  const res = runScript(repo);
  record(
    "2.12 degradation A - unresolvable base ref: staleness alone (stderr notice)",
    /could not resolve origin\/main or main/.test(res.stderr) && /staleness/.test(res.stderr),
    evidence(res),
  );
  record(
    "2.12 degradation A - unresolvable base ref: fresh change still exempt",
    res.status === 0 && /complete but in flight/.test(res.stdout),
    evidence(res),
  );
}

export function caseNonGitDir() {
  const dir = makePlainDir();
  mkdirSync(join(dir, "openspec/changes/archive"), { recursive: true });
  writeChange(dir, "non-git-change");
  const res = runScript(dir);
  record(
    "2.12 degradation B - non-git directory: reports unconditionally (stderr notice)",
    /is not a git repository/.test(res.stderr) && /legacy unconditional reporting/.test(res.stderr),
    evidence(res),
  );
  record(
    "2.12 degradation B - non-git directory: reports the complete change",
    res.status === 1 && /non-git-change/.test(res.stderr),
    evidence(res),
  );
}

export function caseCorruptRef() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  // Point origin/main at an absent object: resolution succeeds (git
  // rev-parse --verify --quiet returns the recorded SHA even though the
  // object is missing), then `ls-tree` fails outright (measured probe).
  mkdirSync(join(repo, ".git/refs/remotes/origin"), { recursive: true });
  writeFileSync(
    join(repo, ".git/refs/remotes/origin/main"),
    "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef\n",
  );
  writeChange(repo, "corrupt-ref-change"); // fresh + untracked; would be exempt but for the predicate failure
  const res = runScript(repo);
  record(
    "2.12 degradation C - predicate fails outright (dangling origin/main): unknown -> reports (stderr notice)",
    /could not evaluate whether "corrupt-ref-change" is reachable/.test(res.stderr),
    evidence(res),
  );
  record(
    "2.12 degradation C - predicate fails outright: exit 1, reported",
    res.status === 1 && /corrupt-ref-change/.test(res.stderr),
    evidence(res),
  );
}

export function caseStrayFile() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  writeFileSync(join(repo, "openspec/changes/README.txt"), "stray\n");
  const res = runScript(repo);
  record(
    "2.13 rule 2 preserved - stray file in openspec/changes/",
    res.status === 1 && /stray file in openspec\/changes\/: README\.txt/.test(res.stderr),
    evidence(res),
  );
}

export function caseLeftoverHandoff() {
  const repo = makeRepo();
  mkdirSync(join(repo, "openspec/changes/archive/2026-01-01-old-change"), { recursive: true });
  writeFileSync(
    join(repo, "openspec/changes/archive/2026-01-01-old-change/files-modified.md"),
    "- foo\n",
  );
  const res = runScript(repo);
  record(
    "2.13 rule 3 preserved - leftover files-modified.md in an archived change",
    res.status === 1 &&
      /archive\/2026-01-01-old-change\/files-modified\.md is an executor handoff/.test(res.stderr),
    evidence(res),
  );
}

export function caseNoArchiveDir() {
  const repo = makeRepo();
  mkdirSync(join(repo, "openspec/changes"), { recursive: true }); // deliberately no archive/
  const res = runScript(repo);
  record(
    "2.13 / 1.12 - missing archive/ directory does not crash",
    res.status === 0 && /openspec\/ is clean/.test(res.stdout),
    evidence(res),
  );
}

export function caseNoCompleteChange() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  writeChange(repo, "in-progress-change", { checked: 1, total: 2 });
  const res = runScript(repo);
  record(
    "2.13 - no fully-checked change present emits no exempt diagnostic",
    res.status === 0 && !/complete but in flight/.test(res.stdout),
    evidence(res),
  );
}

export function caseInvalidThreshold() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  git(repo, ["checkout", "-q", "-b", "feature"]);
  writeChange(repo, "invalid-threshold-change");
  commitAll(repo, "add invalid-threshold-change");
  const res = runScript(repo, { OPENSPEC_HYGIENE_STALE_DAYS: "-5" });
  record(
    "2.13 - invalid OPENSPEC_HYGIENE_STALE_DAYS falls back to the 14d default",
    res.status === 0 && /complete but in flight/.test(res.stdout),
    evidence(res),
  );
}
