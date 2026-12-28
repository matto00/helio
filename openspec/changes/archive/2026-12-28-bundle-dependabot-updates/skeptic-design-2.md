## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD c0708b141c015ce23e7e2d58ea8a79f15209826e (artifacts untracked in the worktree).

### What I verified (with evidence)

**The group mechanics now hold with the experiment off.** I walked `core/group_update_all_versions.rb` through the three states.
- (a) No group PR open: `compile_updates_for` (`core/group_update_creation.rb`) returns before `add_handled_dependencies` when `update-types` rejects a name. `mark_handled_for_group_by_name` does nothing without `group-by`. So the ungrouped run opens each major alone, in the same run. Holds.
- (b) A major PR open: only group PRs are looked up (`find_existing_group_pr`). An individual PR blocks no name. Holds.
- (c) A red bundle open: `mark_group_handled` marks every name it contains, so majors wait. Families are excluded by name and go on. Holds, and the design says so.
- `existing_pr_covers_job_directories?` accepts a bundle PR that touches only some of the three directories, so the merged npm block finds its own open PR.

**`ignore` with `update-types` does not hide security updates.** Fetched `ignore_condition.rb`: `return versions if security_updates_only`.

**The waiting majors in Decision 3 are complete.** Read from the commit metadata of 1542, 1516, 1447, 1128, 1144. Not held: 4 npm (`jest-dom` 8, `assets-generator` 2, `plugin-react` 6, `vite-plugin-pwa` 2), 4 sbt (`java-otp`, `protobuf-java`, `mysql-connector-j`, `logstash-logback-encoder`), 1 action (`upload-artifact` 7).

**`openspec validate --strict` passes. `check:dependabot` is green on the old file.**

**What does not hold: the plan parks up to 9 majors as separate PRs and does not count what they cost in CI.**
- I computed full CI runs per open PR-week from `prs100.json` and `ciruns.tsv` (script `skeptic2-runs.mjs` in the scratch directory, run with `. x`):

  | PRs | Runs | Weeks open | Runs per PR per week |
  | --- | --- | --- | --- |
  | several updates, with a major (26) | 129 | 65.6 | 2.0 |
  | one update, a major (3) | 41 | 12.7 | 3.2 |
  | of these, `upload-artifact` (927 and 1144) | 38 | 11.1 | 3.4 |
  | of these, 1079, the only npm one | 3 | 1.6 | 1.9 |
  | for comparison, 746, one npm update without a major | 6 | 4.0 | 1.5 |

- All Dependabot version PRs together cause 274 / 17.6 = 15.6 runs a week today, and those with a major cause about 9.7.
- Nine parked majors, at 1.5 to 2 a week each and 3.4 for `upload-artifact`, cause about 15 to 19 runs a week. That is as much as ALL Dependabot updates cause today, before the bundles and families are added. The estimate assumes that they stay open, which the design itself expects ("a major PR stays open until a person decides"; 1144 has been green and open for 5.8 weeks).
- The proposal gives exactly this as the problem ("170 of those runs were on the 29 PRs that contained a major ... every push to `main` that conflicts reruns it"). The ticket exists because of runner minutes. The Risks section calls the majors "a one-time burst", which covers opening them, not the reruns.
- Decision 7 measures PRs and updates a week, not CI runs. The replay and the January measurement would therefore not show this.

### Stated selection criterion

"For patches and minors the owner has asked for fewer PRs, and a bad one can now be left out by one rule. Per-directory bundles were rejected: `typescript-eslint`, `prettier`, `@types/node` and `tsx` release about weekly, so three bundles mean up to three full CI runs a week for what one covers."

For majors: "There is no major group. Two groups with the same names cannot both work while one PR is open, and a major PR stays open until a person decides. Majors are left to individual PRs, which block nothing."

### Prior change requests

- skeptic-design-1.md #1, overlap: "remove the overlap between a long-lived major group and the minor/patch bundle. No two groups in one block may match the same dependency name when one of their PRs can stay open. Choose a shape that works with the experiment OFF, and show it by walking `run_grouped_dependency_updates` through three states" — RESOLVED (Decision 3, states a to c; checked against the source above).
- skeptic-design-1.md #1, first option: "Say what happens to majors that are not ignored: individual PRs do not mark a group handled, but they count against the open-PR limit, and they appear only when no bundle PR is open." — RESOLVED (Decision 1 on the limit, Decision 3 state c). The numbers behind the limit are Change Request 2.
- skeptic-design-1.md #1, second option: "Ignore all majors per ecosystem and list them another way. ... The ticket says majors "stay separate", so this is an owner question: write it down with options." — RESOLVED (not chosen; handed to the driver as a question, end of Decision 3).
- skeptic-design-1.md #1, third option: "A major group with an explicit name list that the bundle excludes." — RESOLVED (not chosen; it was an option).
- skeptic-design-1.md #1, the check: "Replace it with one that fails when a name matches two groups in a block, with a self-test case built on the current Decision 3 shape." — RESOLVED (Decision 6, second rule; task 2.2; spec "No dependency name matches two groups").
- skeptic-design-1.md #2, replay: "Model "an open group PR suppresses every other group that matches the same name" in the replay, and recompute the expected number for the revised shape." — RESOLVED (Decision 7, task 1.2, with a run that must show the drop).
- skeptic-design-1.md #2, command: "The after-merge command must report how many patch/minor UPDATES arrived (or were merged) as well as the number of PRs, so that a silent stop is not read as a saving. State the expected value for both." — RESOLVED (Decision 7, tasks 3.3 and 4.1; the value for updates comes from the executor's replay).
- skeptic-design-1.md #3: "Correct the `@types/react` root cause in design Context and Decision 2, the proposal, both spec passages that give the refresh as the reason ..., and the planned YAML header comment." — RESOLVED (design Context bullet 1, Decision 2, the proposal, both spec passages, task 3.1).
- skeptic-design-1.md #3, model: "Say plainly that `assignGroup`'s first-match model equals Dependabot's behaviour only when each name matches one group" — RESOLVED (Context: "First-match and Dependabot agree only when each name matches one group").
- skeptic-design-1.md #4: "define the root `react-markdown` case. State which group it belongs to in the merged block, whether the `DECLARED_INDEPENDENT` entry for `/` stays, and how the family-only and coverage rules treat a family name in a directory where the family is not declared. Add a self-test case." — RESOLVED (Decision 2, last paragraph; Decision 6 judges per directory; task 2.2).

### Criterion drift

For patches, minors and families: unchanged (rewording only).

For majors: **substitution**. Round 1 recorded: "Ungrouped majors were rejected: about 9 npm and 15 sbt majors are waiting, they would fill the open-PR limit, and each would rerun CI on every lockfile conflict." The plan now chooses ungrouped majors because they "block nothing". The new reason is sound for what it covers, and round 1 of this gate asked for that direction. But the old argument "each would rerun CI on every lockfile conflict" is dropped without an answer, and the data above shows that it still holds.

### Verdict: REFUTE

One real gap, one number to settle with it, and one contradiction in the spec. The rest of the plan is sound.

### Change Requests

1. **Decision 3, Decision 7, Risks, tasks 1.2, 3.3 and 4.1: count and limit the CI cost of the waiting majors.**
   - State the expected full CI runs a week, before (15.6 for version updates) and after, with the parked majors in it. The replay reports it and the measurement command does too, because this is the figure the ticket is about.
   - Change the shape so that the figure clearly drops. The cheapest way that I see: hold all the majors that wait today with the same named `ignore` + `version-update:semver-major` rules, listed in the how-to under "take a major", so that a person takes one by removing its rule. New majors still arrive alone. Another shape is fine if its number shows the drop. Note that `rebase-strategy: disabled` works on a whole block, bundle and security PRs included.
   - If some majors stay unheld (`upload-artifact` 7 is green and ready), say who decides on them and what each costs a week while it waits.
2. **Decision 1: `open-pull-requests-limit: 10` leaves no margin.** Six npm groups can be open and exactly four npm majors are not held, which is 10 on the first day. At the limit Dependabot stops opening PRs, the bundle included (options reference, lines 548 to 551). The comment that the plan deletes records this very failure ("saturated, silently suppressing further frontend updates"). Three limits of 10 + 15 + 10 become one of 10. Use a higher value (15 or more), or show from the shape chosen under request 1 that 10 cannot be reached, and write the reason in the YAML comment.
3. **Spec: the unchanged requirement "Grouping is mechanically enforced" contradicts the plan.** It still says that the check "applies Dependabot's first-match group-assignment semantics", while Decision 6 replaces that model with the one-group rule and may delete the first-match function. Add it to the MODIFIED requirements.

### Non-blocking notes

- "The first run after the merge closes the old group PRs" is stated as fact. In the source that I have, a refresh of a removed group only logs a warning and returns (`core/refresh_group_update_pull_request.rb`, `perform`); any closing would be done by GitHub's service, which nobody here can read. Write it as expected, not known, and let the after-merge list say what to do when 1542, 1516, 1447, 1144 and 1128 stay open. They would count against the limit and duplicate the new PRs.
- `vite-plugin-pwa` 1.3.0 accepts only `@vite-pwa/assets-generator` ^1.0.0; 2.0.0 accepts both. So `assets-generator` 2 cannot install before `vite-plugin-pwa` 2. One line in the how-to, or in the ignore comment, saves a red PR.
- The window 2027-01-03 to 01-30 assumes that the merge is before 2027-01-03. Say that it moves with the merge date.
- In the per-directory `markdown` entry for `/`, an "exactly one member" family is unusual. A short comment in `declared.mjs` will keep someone from deleting it.
