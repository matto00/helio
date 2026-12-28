## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 6412f99289ec9ce92a577797a5f4627c747101e1 against c0708b141.

### Phase 1: Spec Review — FAIL

The configuration itself does what the ticket asks. Three things do not hold:

- `ignore` rules are not checked, although the how-to tells people to write them by hand (change request 1).
- "No dependency name matches two groups ... The grouping check SHALL fail otherwise" is not true for sbt and github-actions (change request 2).
- `proposal.md` and `design.md` state figures that the committed evidence contradicts (change request 3).

Constraints C1 to C4 are honoured. No workflow or hook file changed.

### Phase 2: Code Review — FAIL

Gates: `gate-run.sh check` returned REUSE for lint, format-check, check-dependabot, check-dependabot-selftest and check-openspec (key 2a1bf4db, all exit 0). I read those logs and the auto-merge self-test log. Spot check of my own: the self-test and the check, 24/24 and OK, 0.03 s each.

Probe: 28 faults planted in memory in the real `dependabot.yml`, run through the check and through the SchemaStore schema. The script is `.concertino/scratch/HEL-2295/ev-faults.mjs`; no file was changed.

Caught (11): npm block deleted, a directory dropped, two ecosystem misspellings, top-level key typo, second npm block over `/frontend`, scalar pattern (as a crash, exit non-zero), tab indentation, member removed from its group, a package excluded from the npm bundle, a pattern typo in a family.

Passed the check with 0 errors (17; two are harmless or by design and not in the table: the npm bundle without `patterns`, and an extra `exclude-patterns` entry in the sbt bundle):

| Fault | Schema |
| --- | --- |
| ignore: `update-types: ["semver-major"]` | invalid |
| ignore: `update-types: ["version-update:minor"]` | invalid |
| ignore: key `update-type` | invalid |
| ignore: key `dependency` instead of `dependency-name` | invalid |
| ignore: a name with neither `update-types` nor `versions` (hides everything) | valid |
| ignore: a new rule with `versions` (the doc says never) | valid |
| a second `ignore:` key in the npm block | YAML duplicate-key error |
| sbt: groups `org.apache.*` and `org.apache.spark:*` side by side | valid |
| `applies-to: "security-update"` | invalid |
| `interval: "week"`, no `schedule`, both `directory` and `directories` | invalid |
| sbt or github-actions block deleted; limit 0 | valid |

### Phase 3: UI Review — N/A

No UI-affecting file changed.

### What I verified and found true

- **Replay.** Rerun gives the committed output. The doc's ranges follow from it: PRs 2.6 to 3.5 a week = 10 to 14; npm and actions updates 8.0 to 10.5 a week = 32 to 42; CI runs 10.3 to 11.2 a week = 41 to 45. The major-group variant shows the blocked updates (5.5 a week).
- **Measuring command.** Extracted from the doc and run for the "before" window: 17, 6, 4, 46, 6, 165, 59, exactly as the doc says. `--limit 50` is refused by GitHub, so the "49" claim is right.
- **YAML comments.** Checked against PR data, job logs, dependabot-core, the docs and npm: 48 lint errors for hooks 7.1.1; all 14 e2e legs red on #1447; `audit-ci` 8 removed `--directory`; `parse5` 8 ESM error; `json-schema-validator` 3 compile error; `typescript` 6 typecheck error on #1128; Node 22 in the workflows; `vite-plugin-pwa` 1.3 accepts only assets-generator 1; the "never tried alone" majors only ever came in groups of 8 or more. All true.
- **How-to.** The auto-merge job does test `workflow_run.actor`, so the rerun claim and the "do not push" claim hold. `gh pr checkout <n> --detach` is a valid flag. In a throwaway worktree, step 3's `npm install` put back `parse5@7.3.0` on #1516 and `eslint-plugin-react-hooks@7.0.1` on #1447 without a dependency conflict (lockfile only).

### Overall: FAIL

### Change Requests

1. **Check the `ignore` rules** in `scripts/check-dependabot-groups/rules.mjs` (and `yaml.mjs` for the last point). Step 4 of "When a bundle is red" tells a person who does not know Dependabot to write one, and design Decision 6 gives the reason for an unknown-key rule: GitHub reports a bad file only after the merge. A typo there invalidates the file, so all Dependabot version updates stop, not just the one. Today it passes the hook and CI. Fail, naming the block and the rule, when:
   - an ignore item has a key other than `dependency-name`, `update-types`, `versions`, or has no `dependency-name`;
   - an `update-types` value is not `version-update:semver-patch`, `-minor` or `-major`;
   - an item has no `update-types`, unless it is one of the five existing `versions` rules (`typescript`, `eslint`, `@eslint/js`, `js-yaml`, `react-grid-layout`), listed by name. This makes the doc's "never `versions`" and the spec's security requirement hold;
   - a mapping repeats a key (`parseMapping` silently keeps the last one, so a second `ignore:` drops every held major).

   Each with a self-test case on its reason text and a mutation (C1, C3).

2. **One name, one group for sbt and github-actions.** `checkOneGroupPerName` in `rules.mjs` compares other groups only with the bundle, so two named groups that overlap pass. That contradicts the spec's SHALL and rule 2 in the header of `check-dependabot-groups.mjs`. Compare every pair of groups in a block without a manifest: fail when a pattern of one matches a pattern of the other (`matchesPattern("org.apache.*", "org.apache.spark:*")` is already true). Add a self-test case.

3. **Correct the "before" figures** in `proposal.md` (Why) and `design.md` (Decisions 3 and 7). They say 274 runs, 170 of them on the 29 PRs with a major, and 15.6 a week. `evidence/prs.json` and the replay say 255, 151 and 14.5 for the same 85 PRs. The PR text will be written from these. Task 3.3 asks for figures that agree.

### Non-blocking Suggestions

- `docs/dependency-management.md`, step 5: when the set of packages changes, Dependabot closes the PR and opens a new one (`refresh_group_update_pull_request.rb`). Say so, or the reader looks for the result on a closed PR.
- Step 2: `ci-complete` is red whenever any job is. Tell the reader to skip it and open another red job.
- Step 3: the clean-up command is buried at the end of the "skip this step" sentence. Give it its own line.
- "Measuring it": the command's CI figure also counts security PRs and PRs opened before the window. The expected 40 to 45 comes from version PRs only, so a result a few runs higher is still as expected. One sentence would prevent a wrong conclusion.
- The check passes when the sbt or github-actions block is deleted, and on a wrong `applies-to` or `interval` value. A required-ecosystem list and value sets would be cheap, but nobody is told to edit those lines.
