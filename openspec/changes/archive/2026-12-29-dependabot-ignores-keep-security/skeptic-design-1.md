## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 2a139f2132ec701638eabd1b591dc6eaabee5d69 (artifacts uncommitted in the worktree).

### What I verified (with evidence)

- **`update-types` spares security updates.** I compared the scratch `ignore_condition.rb` and `job.rb` with
  dependabot-core `main` today: identical. `ignored_versions` returns only `versions` when `security_updates_only`.
  `job.rb` `ignore_conditions_for` passes `security_updates_only?` through, and `create_security_update_pull_request.rb:244`
  uses that result. `job.rb:516` also logs "(doesn't apply to security update)" for each update type, a second
  confirmation of intent.
- **The docs quotes are right.** I fetched the options reference from docs.github.com. `ignore` and `allow` carry the
  security shield; the "only affects version updates" sentence stands under `allow` only. The design's admission that the
  docs are silent for `ignore` is correct, so resting on the code is the right basis for the first criterion.
- **The probe reproduces.** I ran `probe.rb` again: same output, same as the file in `evidence/`. The newest versions in
  its input equal `npm view` today. The installed versions match the three lock files.
- **Held versions stay held.** For all five, "held by old only" is none. TypeScript 6 is already held by HEL-2295's rule.
- **react-grid-layout.** npm: 2.2.4 is the last 2.2 release, 2.3.0 the next minor. GitHub compare of 1468c0f and 2.4.0:
  ahead 87, behind 0, so the "unreleased" comment is out of date. The case where the installed version moves past 2.2 is
  stated, and it holds more, not less.
- **js-yaml advisories.** GitHub's advisory API gives four against 4.x: 2026-06-15, 07-20, 08-06 and 09-08, each with a 4.x fix.
- **Groups.** No group sets `applies-to`. PR 1625 took prettier 3.8.1 to 3.8.5 while 3.10.3 is the latest.
- **Auto-merge.** `dependabot-auto-merge.yml` merges patch and minor, labels a major. Design decision 4 is right.
- **Check.** `VERSIONS_RULES` is used only in `rules.mjs`; the self-test case that allows it is "(dd)". `exclude-paths` and
  `cooldown` affect version updates only by the docs, and `target-branch` takes the options off security updates. So
  `versions`, a rule with no levels, and `allow` are the ways to hide a security update, and all three will fail.
- **Coverage.** Every acceptance criterion has a task and a saved red or green proof. `openspec validate --strict` passes. The
  MODIFIED requirement heading matches the main spec, and its text agrees with the design. No workflow, permission or
  package version is touched.

### Stated selection criterion

"The other way, `versions: [">=2.3.0"]` with a comment "cannot arrive", loses every security fix from 2.3.0 on. It is worse."

### Verdict: CONFIRM

### Non-blocking notes

- Task 1.5, `dependabot.yml` header: say in a few words that the claim on `update-types` comes from dependabot-core's code
  (`ignore_condition.rb`), since the docs do not state it. The ticket asked for the check against the docs, and the next
  reader will look there.
- The `allow` error text should say that an `allow` list *can* limit security updates: an entry for `*` would not.
- The corrected react-grid-layout comment should keep the 20/20 test as the one open condition for removing the rule.
