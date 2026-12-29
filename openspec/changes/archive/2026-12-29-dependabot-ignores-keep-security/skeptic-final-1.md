## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at 50dc0edf24d31ff17032148d23ab0dad9af2843a. Base resolved live: 2a139f2132ec701638eabd1b591dc6eaabee5d69.

### What I verified (with evidence)

**AC 1, a security update for each of the five arrives, checked against GitHub.** Met, as far as it can be before the merge.

- GitHub's options reference (`opt.md`) marks `ignore` for security updates and does not say that `update-types` spares
  them. The header of `.github/dependabot.yml` says exactly that, and names the code as its source.
- The code does say it. `ignore_condition.rb`: `return versions if security_updates_only`. `job.rb` passes that flag in
  `ignore_conditions_for`, and logs "(doesn't apply to security update)" for update types.
- I ran the committed probe again on dependabot-core's own class: same output as recorded. Security updates hidden by the
  new rules: none, for all five.
- No block sets `allow` and no group sets `applies-to`.

**AC 2, held versions still don't arrive.** Met.

- Installed versions read from the three lock files: typescript 5.9.3 (all three), eslint 9.39.3, @eslint/js 9.39.5,
  js-yaml 4.3.3, react-grid-layout 2.2.4. They match the design's table.
- npm lists 2.3.0, 2.4.0, 3.0.0 and 3.1.0 above react-grid-layout 2.2.4. Minor plus major hides all four and still lets
  2.2.x through. `version.rb` gives `>= 2.3.a, < 3` and `>= 3.a`, so there is no gap between the two.
- For the other four, major holds everything the old range held (typescript 6 was already held).
- Live support: bundle #1625 took prettier to 3.8.5 only, held by the same kind of rule.
- "released in 2.4.0" is right: GitHub compare gives 2.4.0 ahead 87, behind 0 of 1468c0f.

**AC 3, the check fails on a rule that hides security updates.** Met.

- `node scripts/check-dependabot-groups.mjs`: OK, exit 0. Self-test: 42 passed, 0 failed, 42 total, exit 0.
- Nine faults of my own, in memory on the real file (`.concertino/scratch/HEL-2311/skeptic-final/probe-output.txt`): each of
  the first four rules put back to `versions`; `versions` beside `update-types`; a block-list `versions` on an sbt
  wildcard; `versions: ["*"]` and an `allow` list in the Actions block; an empty `update-types`. All nine fail with the
  right message. The unchanged file passes.
- `evidence/red-old-config.txt` names all five old rules; `evidence/red-selftest.txt` shows the three new cases red first.
- No other key the checker accepts hides a security update: the docs mark `exclude-paths`, `cooldown` and
  `open-pull-requests-limit` as version updates only.

**Gates and scope.** `commit-2.txt` ends with the hook's jest runs, 1448 and 14351 passed, and the commit 5eb0fd2ca with the
hooks on. The later commit has report files only. The isolation transcripts for both scripts exist. The diff touches the
Dependabot file, the check, the doc and the change folder: no workflow, permission or package version.

**Docs.** The held table matches the configuration, and the auto-merge sentence matches the policy section below it (patch
and minor merge on green CI, a major waits).

UI: none in this change. No server started, as the lane rules say.

### Verdict: CONFIRM

### Non-blocking notes

- Only the first weekly run and the first real security PR for a held package prove this on GitHub. The design says so.
- I did not check the proposal's count of four js-yaml advisories. Nothing in the change depends on it.
