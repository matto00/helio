## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD c0708b141c015ce23e7e2d58ea8a79f15209826e (artifacts untracked in the worktree).

### What I verified (with evidence)

- **The list of held majors is complete.** I compared each npm lockfile with the registry today (`skeptic3-latest.mjs` in the scratch directory; 16 + 32 + 11 packages read). Every npm major that waits is either held by Decision 3 (`audit-ci`, `parse5`, `typescript`, `@types/node`, `jest-dom`, `assets-generator`, `plugin-react`, `vite-plugin-pwa`) or by a rule that stays (`eslint`, `@eslint/js`, `js-yaml`, `react-grid-layout`, `typescript` 7). From the metadata of #1542 the sbt majors are exactly the five that the design names. The only Actions major is `upload-artifact` 7. So one major PR stays open, not nine.
- **CI runs clearly drop.** From `prs100.json` and `ciruns.tsv`: version-update PRs without a major used 104 runs / 56 PRs = 1.9 each. Two to three such PRs a week give about 3.7 to 5.6 runs, plus `upload-artifact` at 3.4, together about 7 to 9. A red sbt bundle that is rerun can add 1 to 2. Before: 274 / 17.6 = 15.6.
- **The group rules hold.** `core/dependency_group.rb` `contains?` returns false for an excluded name before anything else, so family names never enter the bundle. `core/semver.rb` compares three parts only, and judges against the latest allowed version, as Context and Risks say.
- **Limit.** 15 for the merged npm block: six groups, no npm major open on the first day. That leaves nine places.
- **Spec.** "Grouping is mechanically enforced" is now in MODIFIED, with all three scenarios kept and the first-match wording replaced. `openspec validate bundle-dependabot-updates --strict`: valid.
- **Leftover minors.** `@playwright/test` 1.55.1 to 1.66.1 and `eslint-plugin-react-hooks` 7.0.1 to 7.1.1 are the two that Decision 5 leaves out. Task 1.3 probes the rest of the root set (`globals`, `jest`, `prettier`, `ts-jest`, `typescript-eslint`).
- **Coverage of the ticket.** Each "Done when" line has a task: number and measurement 1.2, 3.3, 4.1; families and majors 2.1, 2.2, 3.1; one bad update 4.1, 4.2; security 2.2; auto-merge unchanged, C2.

### Stated selection criterion

"For patches and minors the owner has asked for fewer PRs, and a bad one can now be left out by one rule. Per-directory bundles were rejected: `typescript-eslint`, `prettier`, `@types/node` and `tsx` release about weekly, so three bundles mean up to three full CI runs a week for what one covers."

For majors: "There is no major group. Two groups with the same names cannot both work while one PR is open, and a major PR stays open until a person decides. Majors are left to individual PRs, which block nothing." and "The cost of a waiting major is CI. ... So every major that waits today, except one, is held by a named rule".

### Prior change requests

- skeptic-design-1.md #1, overlap: "No two groups in one block may match the same dependency name when one of their PRs can stay open. Choose a shape that works with the experiment OFF, and show it by walking `run_grouped_dependency_updates` through three states" — RESOLVED (Decision 3, states a to c; no major group).
- skeptic-design-1.md #1, first option: "Say what happens to majors that are not ignored: individual PRs do not mark a group handled, but they count against the open-PR limit, and they appear only when no bundle PR is open." — RESOLVED (Decision 1, limit; Decision 3, state c).
- skeptic-design-1.md #1, second option: "Ignore all majors per ecosystem and list them another way. ... so this is an owner question: write it down with options." — RESOLVED (not chosen; end of Decision 3 hands it to the driver).
- skeptic-design-1.md #1, third option: "A major group with an explicit name list that the bundle excludes." — RESOLVED (an option, not chosen).
- skeptic-design-1.md #1, the check: "Replace it with one that fails when a name matches two groups in a block, with a self-test case built on the current Decision 3 shape." — RESOLVED (Decision 6, second rule; task 2.2).
- skeptic-design-1.md #2, replay: "Model "an open group PR suppresses every other group that matches the same name" in the replay, and recompute the expected number for the revised shape." — RESOLVED (Decision 7; tasks 1.2, 3.3).
- skeptic-design-1.md #2, command: "The after-merge command must report how many patch/minor UPDATES arrived (or were merged) as well as the number of PRs ... State the expected value for both." — RESOLVED (Decision 7: "The command in the doc reports the same values", "The doc states the expected value of each"; task 4.1).
- skeptic-design-1.md #3: "Correct the `@types/react` root cause in design Context and Decision 2, the proposal, both spec passages ..., and the planned YAML header comment." — RESOLVED (Context bullet 1, Decision 2, proposal, spec, task 3.1).
- skeptic-design-1.md #3, model: "Say plainly that `assignGroup`'s first-match model equals Dependabot's behaviour only when each name matches one group" — RESOLVED (Context bullet 1; Decision 6 retires the function).
- skeptic-design-1.md #4: "define the root `react-markdown` case. State which group it belongs to in the merged block, whether the `DECLARED_INDEPENDENT` entry for `/` stays, and how the family-only and coverage rules treat a family name in a directory where the family is not declared. Add a self-test case." — RESOLVED (Decision 2, last paragraph; Decision 6; spec "SHALL be declared for each of them"; task 2.2).
- skeptic-design-2.md #1, number: "State the expected full CI runs a week, before (15.6 for version updates) and after, with the parked majors in it. The replay reports it and the measurement command does too" — RESOLVED (Decision 7, third bullet and the paragraph on the command; the after value comes from the executor's replay, and my own estimate above shows that it drops).
- skeptic-design-2.md #1, shape: "Change the shape so that the figure clearly drops. The cheapest way that I see: hold all the majors that wait today with the same named `ignore` + `version-update:semver-major` rules, listed in the how-to under "take a major"" — RESOLVED (Decision 3; task 4.1; list checked above).
- skeptic-design-2.md #1, unheld majors: "If some majors stay unheld (`upload-artifact` 7 is green and ready), say who decides on them and what each costs a week while it waits." — RESOLVED (Decision 3: the owner decides, and a cost is given). The cost is too low; see the first note.
- skeptic-design-2.md #2: "`open-pull-requests-limit: 10` leaves no margin. ... Use a higher value (15 or more), or show ... that 10 cannot be reached, and write the reason in the YAML comment." — RESOLVED (Decision 1: 15, with the comment).
- skeptic-design-2.md #3: "the unchanged requirement "Grouping is mechanically enforced" contradicts the plan ... Add it to the MODIFIED requirements." — RESOLVED (it is there, and agrees with Decision 6).

### Criterion drift

Patches, minors and families: unchanged.

Majors: **refinement** of round 2. "Block nothing" stays, and CI cost is now a stated criterion beside it. This answers the argument that round 2 found dropped ("each would rerun CI on every lockfile conflict"): the known majors are held by rule, and the one that is not has a stated cost and a named decider. Against round 1 the choice did change (a major group then, none now). That substitution is justified on its own by the blocking mechanism, and both round 1 arguments are answered: the open-PR limit by 15 and the holds, the CI reruns by the holds.

### Verdict: CONFIRM

### Non-blocking notes

- **Correct the cost of `upload-artifact` before it goes to the owner.** Decision 3 says "about 2 runs a week". The data says 3.4: 38 runs over 11.1 open weeks (927: 19 in 5.3; 1144: 19 in 5.8). The range "about 2 to 3 runs" for a PR with a major is right for those with several updates (2.0) and slightly low for single ones (3.2). Use 3.4 in the owner question and in the replay's estimate.
- The estimate of runs after the change should also name the sbt bundle, which the design expects to stay red at first. A long-lived red PR is rerun more often than the average PR without a major.
- `@playwright/test` and `eslint-plugin-react-hooks` lose all minors until a person removes the rule. List them in the how-to next to the held majors, so that they are not forgotten.
- Decision 6 allows the first-match function to stay "unless the replay needs it for the old file". If it stays, keep it in `evidence/`, not in the check.
