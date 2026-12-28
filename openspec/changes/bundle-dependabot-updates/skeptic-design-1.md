## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD c0708b141c015ce23e7e2d58ea8a79f15209826e (artifacts untracked in the worktree).

### What I verified (with evidence)

**1. A parked major group stops the patch/minor bundle. This breaks the plan's main outcome.**

- Dependabot assigns names to a group by `patterns` / `exclude-patterns` / `dependency-type` only. `update-types` is applied later, per dependency (`core/dependency_group.rb` `contains?`, `core/semver.rb`). So with Decision 1 plus Decision 3, `npm-major` and `npm-minor-patch` hold the SAME names.
- `core/group_update_all_versions.rb` `run_grouped_dependency_updates` handles groups that have an open PR FIRST, whatever the declaration order. It calls `mark_group_handled(group, defer_update_types: true)`. Every other group then skips those names (`core/group_update_creation.rb` `skip_dependency?`: "already been handled by a previous group").
- The only escape is `update_types_may_reject?` (`core/dependency_snapshot.rb`). It returns false unless the experiment `individual_prs_for_semver_excluded_dependencies` is on.
- That experiment is off for this repo. Every Dependabot job log prints its job definition. I read runs 52048069535 (npm `/frontend`, 2026-12-27), 52048069603 (npm `/`), 52048124596 (github-actions) and 52243857203 (sbt, 2026-12-28). All four print the same 14-entry `experiments` list, and the flag is not in it.
- The marking happens here today. Run 52048069535: "Detected existing pull request # for the dependency group 'dev-dependencies'" / "Marking group 'dev-dependencies' as handled." / "Adding dependencies as handled: (every name the group matches ...)". The github-actions run then ends "Found no dependencies to update after filtering allowed updates".
- Upstream says the same. dependabot-core issue 10492 is open and uses exactly the config `major: [major]` + `minor: [minor, patch]`. In issue 14202 the author of the fix writes: "There is no configuration workaround ... with a `patterns: ["*"]` minor/patch group open, a second `update-types: ["major"]` group gets nothing — including when it is listed first". PR 16113 merged on 2026-10-09, "behind a flag, off by default". A user on issue 15054 still saw the old behaviour on 2026-11-02.
- Consequence. Decision 3 says a major PR is "not expected to merge as it is", so it stays open. As soon as the first `npm-minor-patch` PR merges, no new one is opened while `npm-major` is open. The same holds for sbt and github-actions. Patch and minor updates outside the families then stop, silently, with successful Dependabot runs. In the other direction, an open minor/patch bundle stops a new major PR.
- The planned measurement would hide this: it counts PRs, so fewer PRs from starvation reads as success.

The design knows this mechanism ("an existing group PR marks everything it matches as handled, so an earlier family group skips it") and applies it to families only.

**2. The stated cause of the `@types/react` leak is wrong.** The design (Context, Decision 2), the proposal and the spec delta blame the refresh of an open group PR. Run 52048069535 logs, during plain group assignment: "Skipping @types/react for group 'react' - belongs to more specific group 'dev-dependencies'". The cause is `core/pattern_specificity_calculator.rb`: a group with no `patterns` scores 500, and `@types/react*` scores about 98. It happens on every job. Dependabot is therefore not purely first match wins, although the docs and `assignGroup` say so. `exclude-patterns` still fixes it (`contains?` returns false), so the remedy stands. The rationale, the config comments and the check's model would be recorded falsely.

**3. Merged-block collision on `react-markdown`.** `react-markdown` is a production dependency of BOTH `/` (`DECLARED_INDEPENDENT` for `/`) and `/frontend` (family `markdown`). In one block the `markdown` group also matches the root copy, and the bundle excludes it by name. Decision 7 judges families per directory. Read that way, the root copy is outside the family in `/`, so it breaks "matches no manifest package outside the family" and also "every npm package outside the families is in one minor/patch group". The artifacts do not mention it.

**Checks that held**
- Security updates: `from_job_config` filters groups by `applies_to`, the default is `version-updates`, and the docs agree. `ignore` with `versions` hiding security fixes is correctly handed to the driver.
- The `update-types` rule is judged against the latest allowed version (`semver.rb`), as the design says.
- #1447 has 48 lint errors (log1447). #1516 fails on loading `parse5` (log1516).
- All six open PRs match the table's numbers, sizes and labels.
- `sim.mjs` reproduces 2.39 a week (nameset, cross-directory) and 3.19 a week pure patch/minor before.
- `check:dependabot` is green on the old file. `openspec validate --strict` passes. The auto-merge workflow needs no change.

### Stated selection criterion

"For patches and minors the owner has asked for fewer PRs, and the blast radius now has an answer it did not have: the bad one is left out by one rule. Per-directory bundles were rejected: `typescript-eslint`, `prettier`, `@types/node` and `tsx` release about weekly, so three bundles mean up to three full CI runs a week for what one covers."

For majors: "One bounded PR each that is not expected to merge as it is ... Ungrouped majors were rejected: about 9 npm and 15 sbt majors are waiting, they would fill the open-PR limit, and each would rerun CI on every lockfile conflict."

### Verdict: REFUTE

### Change Requests

1. **Decision 3 (with Decisions 1, 4, 6 and 7, the spec and tasks 2.2 / 3.1): remove the overlap between a long-lived major group and the minor/patch bundle.** No two groups in one block may match the same dependency name when one of their PRs can stay open. Choose a shape that works with the experiment OFF, and show it by walking `run_grouped_dependency_updates` through three states: (a) no group PR open, (b) major PR open and bundle just merged, (c) red bundle open. Options to weigh, not an order:
   - No major group. The known waiting majors get named `ignore` rules with `update-types: ["version-update:semver-major"]`, as sbt already does for four families. Those packages' own minors then return to the bundle, which today's design gives up. Say what happens to majors that are not ignored: individual PRs do not mark a group handled, but they count against the open-PR limit, and they appear only when no bundle PR is open.
   - Ignore all majors per ecosystem and list them another way. No major PR would arrive any more. The ticket says majors "stay separate", so this is an owner question: write it down with options.
   - A major group with an explicit name list that the bundle excludes. It is disjoint and works, but those packages lose their patch and minor updates.

   The check's rule "every npm package is in one minor/patch group AND in one major group" would enforce the defect. Replace it with one that fails when a name matches two groups in a block, with a self-test case built on the current Decision 3 shape.

2. **Decision 8, tasks 1.2 / 3.3 / 4.1: the replay and the measurement must be able to show starvation.** Model "an open group PR suppresses every other group that matches the same name" in the replay, and recompute the expected number for the revised shape. The after-merge command must report how many patch/minor UPDATES arrived (or were merged) as well as the number of PRs, so that a silent stop is not read as a saving. State the expected value for both.

3. **Correct the `@types/react` root cause** in design Context and Decision 2, the proposal, both spec passages that give the refresh as the reason ("A family group holds its whole family ...", "Group assignment is unambiguous ..."), and the planned YAML header comment. The cause is pattern specificity at assignment (evidence above). Say plainly that `assignGroup`'s first-match model equals Dependabot's behaviour only when each name matches one group, which is the reason for the exactly-one rule.

4. **Decision 7 and task 2.2: define the root `react-markdown` case.** State which group it belongs to in the merged block, whether the `DECLARED_INDEPENDENT` entry for `/` stays, and how the family-only and coverage rules treat a family name in a directory where the family is not declared. Add a self-test case.

### Non-blocking notes

- `rebase-strategy` also applies to security-update PRs (options reference, line 741). Decision 6 therefore stops automatic rebasing of GitHub Actions security PRs too. Say so in the comment and the how-to. If the major group goes, check whether Decision 6 is still needed.
- Give the sbt and github-actions minor/patch groups explicit names in the design. Only the major names are stated.
- `main()` in `check-dependabot-groups.mjs` builds manifests from `u.directory` and swallows a missing manifest. With `directories` that would skip coverage silently. Task 2.1 should name this file and make a listed directory without a `package.json` an error.
- The spec text "SHALL exclude every family member from each catch-all by name" is fine as is.
- Job logs I read are in `/home/matt/Development/helio/.concertino/scratch/HEL-2295/skeptic-deplog-*.txt` (`52048048124` is an empty bad-id fetch; ignore it).
