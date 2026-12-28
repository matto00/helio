## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at ab6773942a1d55c746755f1d03b0dd453e2b42fd plus the uncommitted change folder. No suite was run.

### What I verified (with evidence)

- **D1:** `harness.mjs:89` registers the forced skip at import, and the entry's final summary keys on `skippedCases`. Short-circuiting keeps both probes' assertions (exit code, probe name, fatal token). Sound.
- **D2:** `psql.cjs` passes `timeout` to `spawn` and rejects on `error` without clearing anything. Cause and fix match the code.
- **D4:** `backend` is in `GATED_JOBS` and `backend-compile` in `KEPT_JOBS` (`ci-main-reuse/verdict.mjs`). Moving the step is needed and correct. The first parent of a PR merge commit with `fetch-depth: 2` gives the right diff. The covered list holds everything the self-test starts or sources. 730 + 45 = 775 s < 900 s.
- **D5:** the present spec builds its own config text. Both real settings are at `application.conf:115` and `:161`. Sound.
- **D7:** `.prettierignore` does exclude `openspec`. The hook checks that open `openspec/` are the four always-run ones, plus `check:openspec:selftest` (own fixtures). Every jest hit I found for `openspec/` is a comment. A git probe in a throwaway repository showed that a partial commit uses `next-index-*.lock`, so the staged list is right there. The amend case is not right (request 1).
- **D3:** I read the bodies of 15 of the affected specs, and the code at every fault pointer in the table; all pointers land on related code. The thinning, webhook, rows-pool, REST, SQL and deadline edits keep their checks as described, apart from requests 4 to 6.
- **D6:** I read V96, V98 migration, V106, V114, V117, V118, V123, V94, V148, Soften, PipelineOnly and DatasetRowsReader, in parts for the longest ones. The targets of the moves exist (`PipelineSharingAclSpec`, `AuthServiceSpec:179`, `PipelineRootWriteGrantsSpec`). `RlsPolicyGuardSpec:187-190` already pins FORCE RLS and the policy names of both audit tables.
- `prior-reports.sh`: count=0.

### Stated selection criterion

"Rule for every item: the same faults are still caught. Each item needs a deliberate fault that is red."

### Verdict: REFUTE

The plan is sound in most places. These six points would lose a check, or leave one open to being lost, against the ticket's own hard rule.

### Change Requests

1. **D7: `git commit --amend` skips the code checks for a commit that holds code.** The scope script compares the index with `HEAD`; on an amend, `HEAD` is the commit being replaced. Probe: commit `code.ts` with `-n`, stage one report, amend. The hook saw only `openspec/changes/c/r.md`, while the resulting commit held `code.ts` and the report. The plan would answer `reports-only`. Today that amend runs everything. It contradicts AC 7 ("any other file ... runs everything") and the spec text "every path in the commit". Git sets no variable that tells a pre-commit hook about an amend. The design never mentions amend, and it is not in the task 5.2 case list. Decide it: either close it (for example, answer `reports-only` only when `HEAD`'s own change is also reports-only, which costs one full run per code commit), or accept it openly with the reason, and correct AC 7, the spec requirement and the Risks. In both cases add amend to the 5.2 cases.

2. **D6: the classes that need the owner's yes were picked by no stated criterion, and similar ones are missing.** C2 and test rule 6 cover sign-in, permissions, RLS, secrets, billing and data loss, class by class. Only four classes were put to the owner (`events.jsonl`, the one `escalation.raised`). The removal list also holds:
   - `V148UsersEmailLowerUniqueMigrationSpec`: sign-in identity, with "never merge or drop rows" and "changing nothing" cases;
   - `V106DatasetRowsMigrationSpec` and `DatasetRowsReaderBehaviorPreservingSpec`: stored rows survive losslessly;
   - `V123StripExistingGhostLayoutItemsSpec`: its header says a wrong repair would "wipe the live ones".

   If V119 cleanup counts as data loss, these do too. State the criterion, apply it to all 16 classes in a table, and add every match to the pending owner question. If the ticket's general "owner approved" is held to cover them, write that down with the reason why it does not cover the other four.

3. **D6: `V94OutputsMigrationSpec` still guards something live and is removed with no move.** It migrates to the latest schema and checks that `panels.kind` is NOT NULL (`V94OutputsMigrationSpec.scala:266-273`). `git grep is_nullable -- backend/src/test` finds no other test of it, and I found no test that expects the null refusal. A later migration that drops the constraint would go unseen. Move the check to a spec at the current schema and show it red with a temporary migration, or name the test that catches it. Also state that `V94OutputsMigrationDataAndRlsSpec` and `V94OutputsMigrationTrunkOrderSpec` stay: they share the fixture that "unused support files go" could sweep up.

4. **D3 BigQueryReadHeap: "No check goes" is false.** Without the flag, CI today still runs `BigQueryTypes.parseSchema` on 10,000 fields and on 300 nested records, and `BigQueryTypes.row` on every measured shape and on a 20,000-element cell. That spec holds the only direct `parseSchema` call in the tests; the others I found go through reads with shallow schemas. A failure on a deep or very wide schema would be missed. Skip only the garbage collection, the sampler and the readings without the flag; keep the build and parse calls with their assertions. Their fault must include one in `parseSchema`, not only `BigQueryRowEstimate:24`, which tests a different spec.

5. **D3 RequestCpu: the fast path is undefined for `excessBelowHashedMap`, and one reading of it is looser.** That method (used by `WideRowRunSameHashSpec` R1) asserts `min(request) - min(twin)`. "One yardstick and three requests" can be read as one twin run. A single noisy, too-high twin makes the excess smaller and hides a fault. State that the twin still runs three times and its minimum is used, and give this method its own deliberate fault. Correct the class count as well: nine spec files call `RequestCpu`, not eight.

6. **D3 shared "start together" helper: its contract is missing, and the per-row fault does not cover it.** Cases will run on daemon threads outside their own `in` block. If the helper swallows a failure, returns early or credits it to another case, the specs stay green. One red run per table row shows this for the faulted branch only. Specify: the same test names and count as before; each `in` waits for its own case and rethrows its failure; a case that never finishes fails; each case is timed from its own start. Add a small test of the helper in which one failing and one never-ending case each turn exactly their own test red.

### Non-blocking notes

- `db/fixtures/hel1410-v118-expected-configs.json` is read by the frontend test `outputConfigTypes.hel1410.test.ts`. It must survive the V118 removal.
- D4: a failure of the step in `backend-compile` now stops all test legs, not one. Put the step after the cache saves, so that a flake on `main` does not also lose the caches; "after the hand-off upload" allows either place. Consider a step timeout.
- D4: `package.json` defines `selftest:ci-sbt` and is not in the covered list. A change to that line would skip the test on its PR.
- D3 OutputHistoryBatchedThin: assert after each restore that the row count equals the seeded count.
- D3 AutoRunTwoInstance: `scheduler.tick()` claims every due pipeline, so one trial's tick will also fire the others. Check that each trial still races its own wake against a tick.
- D2: shorten the limit for the "still kills a stuck psql" proof through a parameter, not a new environment variable in the cleanup command.
