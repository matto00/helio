## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at ab6773942a1d55c746755f1d03b0dd453e2b42fd plus the uncommitted change folder. No suite was run; every finding comes from reading the files.

### What I verified (with evidence)

- **Earlier report:** `prior-reports.sh` gave `READY count=1`; I read skeptic-design-1.md in full.
- **D1, D2, D5:** unchanged in substance since round 1 and still consistent with the code. The forced-skip path reaches the same final summary.
- **D4:** `backend` is in `GATED_JOBS` and `backend-compile` in `KEPT_JOBS` (`scripts/ci-main-reuse/verdict.mjs`). In `ci.yml` the two cache saves are the last non-failure steps of `backend-compile`, and `Upload sbt hang diagnostics` (`if: failure()`) follows them, so the planned place works. The covered list now holds `package.json`, and a step timeout is planned. The modified requirement matches the existing one in `openspec/specs/backend-ci-test-execution/spec.md:198`.
- **D7:** the scope line sits in an `if` test, so a crash gives another string and everything runs, also under `set -e`. `parseHookScripts` reads the hook line by line, so the new `if` block hides no check from the parity guard.
- **D7, the amend decision, judged on its reasons:** accepted. The tree of HEAD went through the hook when it was committed. A second report commit on top gives the same result, which nobody disputes. CI runs everything. Looking at HEAD's own change would run everything for the first report after each code commit, which is the case the ticket comment is about. The `-n` gap is stated in the Risks. AC 7, the spec and task 5.2 now say the same thing.
- **D3:** I read the bodies of the three deadline specs, `SourceRowsSampleBusy`, `AutoRunTwoInstanceDeadline`, `BigQueryReadHeap`, `RequestCpu` and part of `WideSchemaStepClaim`. Each deadline case builds its own server, fixture and claim, so starting them together is possible. `RequestCpu` has nine spec users, as the plan now says.
- **D6:** I read V96, V114, Soften, PipelineOnlyPanelBinding, V98 migration, V148, V94 and the V119 specs, plus most of the V98 guard. `RlsPolicyGuardSpec` pins RLS, FORCE RLS and the policies of all RLS tables at the current schema. So the "FORCE is restored" assertions in V96 and Soften are covered elsewhere.

### Stated selection criterion

"Rule for every item: the same faults are still caught. Each item needs a deliberate fault that is red."

For D6: "Criterion for a further yes per class: it asserts that a user's stored rows or settings survive or are deleted, or it is about sign-in, access (RLS included) or a security setting."

### Prior change requests

- skeptic-design-1.md #1: "**D7: `git commit --amend` skips the code checks for a commit that holds code.** ... Decide it: either close it ..., or accept it openly with the reason, and correct AC 7, the spec requirement and the Risks. In both cases add amend to the 5.2 cases." — RESOLVED (D7 "Amend: ... Accepted"; AC 7 "differs from HEAD"; spec scenario "Amend with a report"; the Risks entry; task 5.2 lists amend)
- skeptic-design-1.md #2, four arguments:
  - "State the criterion" — RESOLVED (D6, first paragraph)
  - "apply it to all 16 classes in a table, and add every match to the pending owner question" — UNRESOLVED (the table exists, but `SoftenAppearancePresets` and at least V96 meet the criterion and are marked "not needed"; request 1 below)
  - V148, V106, DatasetRowsReader and V123 named as missing — RESOLVED (all four are marked "asked", and are in the second `escalation.raised` of `events.jsonl`)
  - "If the ticket's general "owner approved" is held to cover them, write that down with the reason why it does not cover the other four." — RESOLVED (no longer applies: the plan asks class by class)
- skeptic-design-1.md #3, two arguments:
  - "Move the check to a spec at the current schema and show it red with a temporary migration, or name the test that catches it." — RESOLVED (D6 table, V94 row; "Moved checks are shown red with a temporary, uncommitted migration"; task 3.1)
  - "Also state that `V94OutputsMigrationDataAndRlsSpec` and `V94OutputsMigrationTrunkOrderSpec` stay" — RESOLVED (D6, below the table)
- skeptic-design-1.md #4, two arguments:
  - "Skip only the garbage collection, the sampler and the readings without the flag; keep the build and parse calls with their assertions." — RESOLVED (D3 table, BigQueryReadHeap row)
  - "Their fault must include one in `parseSchema`, not only `BigQueryRowEstimate:24`, which tests a different spec." — UNRESOLVED (a `parseSchema` fault is named, but the planned test can't go red on it; request 2 below)
- skeptic-design-1.md #5: "**D3 RequestCpu: the fast path is undefined for `excessBelowHashedMap`, and one reading of it is looser.** ... State that the twin still runs three times and its minimum is used, and give this method its own deliberate fault. Correct the class count as well" — RESOLVED (D3 table: three twins, minimum of each, its own fault through `WideRowRunSameHashSpec` R1, "9 users")
- skeptic-design-1.md #6: "**D3 shared "start together" helper: its contract is missing, and the per-row fault does not cover it.** ... Specify: the same test names and count as before; each `in` waits for its own case and rethrows its failure; a case that never finishes fails; each case is timed from its own start. Add a small test of the helper ..." — RESOLVED (D3 "Contract", and the helper's own small spec in D3 and task 2.2)

### Criterion drift

Unchanged for the plan as a whole. The D6 criterion is new: a refinement, asked for by request 2 of round 1.

### Verdict: REFUTE

Two points, both small. Four of the six earlier requests are closed. One part each of requests 2 and 4 is not.

### Change Requests

1. **D6: the table marks classes as "not needed" that meet the plan's own criterion.** The criterion is "asserts that a user's stored rows or settings survive or are deleted".
   - `SoftenAppearancePresetsMigrationSpec` meets it plainly. The migration rewrites `dashboards.appearance` of every user. The spec asserts that nine custom, mixed, transparent and absent colour settings are byte-identical afterwards, and that the other keys and `last_updated` survive (`untouched.foreach(...)`). That is a user's stored setting, of the same kind as V117 and V118 ("output settings"), which are marked "asked".
   - `V96CanonicalizeInferredSchemaTypeMigrationSpec` rewrites users' `data_sources.inferred_schema` and asserts that the canonical rows and the sibling fields are untouched.
   - `V114BackfillSignupEventsSpec` ("pre-existing rows untouched") and `PipelineOnlyPanelBindingMigrationSpec` ("leave the panel's type_id unchanged", "leave an unbound companion ...") match by the words of the criterion too.

   Fix: mark all four "asked" and add them to the owner question that is still open. For V96, V114 and PipelineOnly, a narrower criterion with its reason is also acceptable (for example: telemetry is not a user's data; the V41 tables no longer exist), as long as it still gives "asked" for V117, V118 and V123. Soften can't be excluded that way.

2. **D3 BigQueryReadHeap: the named fault "`parseSchema` drops nested fields" stays green on the planned test.** The only assertion there without `HELIO_MEASURE=1` is `fields should not be empty` (`BigQueryReadHeapSpec.scala`, schema test). With nested fields dropped, the 300-deep case still returns one top-level field and the wide case still returns 10,000. The row says that every existing assertion stays, but adds none, so C1 can't be met. Fix: add cheap assertions that always run (10,000 fields for the wide schema; 301 levels for the deep one, `nest(300)` down to `nest(0)`), and keep the named fault. Another `parseSchema` fault is acceptable only if it is red on this test, such as one that returns no fields.

### Non-blocking notes

- D6: `events.jsonl` holds two `escalation.raised` and no `escalation.answered`. The yes for the first four classes is recorded only as "relayed by the driver". Record the owner's answer in the log before task 3.2 removes any of them. The final gate will look for it. Task 3.3 already gates the "asked" classes.
- D4: "45 s on a main run's compile stage, which is not on the critical path" is not shown. The backend legs wait for `backend-compile`, so a `main` run that is not reused starts its legs 45 s later. State the measured effect in the timing table instead.
- D3 RestReadDeadline: the four stall kinds hold six cases each, and the retry and TLS cases stand outside them. Say which group those belong to, so that no group goes above 6.
- D6: `V94OutputsMigrationSpec`, `V98PipelineRootsMigrationSpec` and `PipelineOnlyPanelBindingMigrationSpec` are named in comments of about ten kept files. V98's migration file also names one, and it must stay unedited, as the plan says.
