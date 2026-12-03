// Cases where a complete change is reported or exempted by history and staleness (moved verbatim from check-openspec-hygiene.selftest.mjs).
import {
  DAY,
  amendNow,
  backdateRecursive,
  commitAll,
  ensureArchiveDir,
  evidence,
  git,
  makeRepo,
  record,
  runScript,
  seedMain,
  writeChange,
} from "./harness.mjs";

export function caseEscaped() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  writeChange(repo, "escaped-change");
  commitAll(repo, "add escaped-change, on main");
  const res = runScript(repo);
  record(
    "2.6 FIRES - escaped: complete change committed on base branch",
    res.status === 1 && /escaped-change/.test(res.stderr) && /reachable from main/.test(res.stderr),
    evidence(res),
  );
}

export function caseStaleTracked() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  git(repo, ["checkout", "-q", "-b", "feature"]);
  writeChange(repo, "stale-tracked-change");
  const old = Math.floor(Date.now() / 1000) - 20 * DAY;
  const dateStr = `@${old} +0000`;
  commitAll(repo, "add stale-tracked-change", {
    GIT_AUTHOR_DATE: dateStr,
    GIT_COMMITTER_DATE: dateStr,
  });
  const res = runScript(repo);
  record(
    "2.7 FIRES - stale (tracked): backdated author date on a branch absent from base",
    res.status === 1 &&
      /stale-tracked-change/.test(res.stderr) &&
      /inactive for 20d/.test(res.stderr) &&
      !/reachable from/.test(res.stderr),
    evidence(res),
  );
}

export function caseStaleUntracked() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  const dir = writeChange(repo, "stale-untracked-change");
  const old = Math.floor(Date.now() / 1000) - 20 * DAY;
  backdateRecursive(dir, old);
  const res = runScript(repo);
  record(
    "2.8 FIRES - stale (untracked): never committed, dir AND every entry backdated",
    res.status === 1 &&
      /stale-untracked-change/.test(res.stderr) &&
      /inactive for 20d/.test(res.stderr),
    evidence(res),
  );
}

export function caseRebaseDoesNotReset() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  git(repo, ["checkout", "-q", "-b", "feature"]);
  writeChange(repo, "rebased-stale-change");
  const old = Math.floor(Date.now() / 1000) - 20 * DAY;
  const dateStr = `@${old} +0000`;
  commitAll(repo, "add rebased-stale-change", {
    GIT_AUTHOR_DATE: dateStr,
    GIT_COMMITTER_DATE: dateStr,
  });
  amendNow(repo); // moves committer date to now, author date holds
  const res = runScript(repo);
  record(
    "2.9 FIRES - rebase does not reset the clock (%at vs %ct control)",
    res.status === 1 &&
      /rebased-stale-change/.test(res.stderr) &&
      /inactive for 20d/.test(res.stderr),
    evidence(res),
  );
}

export function caseInFlight() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  git(repo, ["checkout", "-q", "-b", "feature"]);
  writeChange(repo, "in-flight-change");
  commitAll(repo, "add in-flight-change");
  const res = runScript(repo);
  record(
    "2.10 DOES NOT FIRE - in flight: feature branch, committed now, absent from base (AC1)",
    res.status === 0 &&
      /in-flight-change/.test(res.stdout) &&
      /complete but in flight/.test(res.stdout),
    evidence(res),
  );
}

export function caseFreshUntracked() {
  const repo = makeRepo();
  ensureArchiveDir(repo);
  seedMain(repo);
  writeChange(repo, "fresh-untracked-change");
  const res = runScript(repo);
  record(
    "2.11 DOES NOT FIRE - freshly written, never committed, mtime now",
    res.status === 0 &&
      /fresh-untracked-change/.test(res.stdout) &&
      /complete but in flight/.test(res.stdout),
    evidence(res),
  );
}
