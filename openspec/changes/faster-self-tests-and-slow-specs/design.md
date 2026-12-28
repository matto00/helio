## Context

Sources: the audit of HEL-2297, and two full readings of the affected test bodies at ab6773942, which corrected it in
about ten places. Rule for every item: the same faults are still caught. Each item needs a deliberate fault that is red.

## Decisions

**D1 Credential self-test** (`scripts/check-no-credential-in-agent-surface.selftest.mjs`, `-selftest/hel996-cases.mjs`).
With `HEL996_FORCE_SKIP_SELFTEST=1` the entry registers the forced skip and goes straight to the final summary; no case
runs. The skipped-case name says that no case ran. In CI that path always exits 1, so the switch can't produce a green run.
The two probes stay as they are. A "baseline is green" scan goes only when it directly follows a scan of the same tree
state that already asserted exit 0, listed one by one in the evidence. The guard (`check-no-credential-in-agent-surface.mjs`
and its modules) is not touched. Faults: drop the `process.env.CI` branch; drop the skipped-cases branch; one mutation of
the guard per removed scan's neighbour case.

**D2 Dev-data timer** (`scripts/dev-data/psql.cjs`). Own the 90 s timer; clear it on `error` and on `close`. Extend the
existing refusal case that starts a missing program: a child process that hits it ends within 10 s. Show once that the
time limit still kills a stuck psql (a stand-in `psql` that sleeps, with a shortened limit).

**D3 Slow backend specs.** No check goes; repeats and serial waits do. T = expected seconds before -> after.

| Spec | Edit | Deliberate fault |
| --- | --- | --- |
| DraftPreviewHeap (232->95) | one run per shape; two more, keep the max, if it is over 86 MB of 96 | `DraftPreviewLimits:29` x2 |
| RestReadDeadline (69->16) | cases of one stall kind start together, 6 at most; the 2 retry and 2 TLS cases form their own group; bounds unchanged | `PinnedExchange:85` +10 s |
| SqlConnectDeadlineStall (67->15) | one group per dialect and stall, 6 at most; bounds unchanged | `SqlConnectDeadline:41` +5 s |
| GuardedObjectFetchDeadline (34->9) | two groups of 5; `Margin` stays 1.5 s | `GuardedObjectFetch:96` +3 s |
| RequestCpu, 9 users (145->75) | fast path: one yardstick, three requests (and three twins in `excessBelowHashedMap`, minimum of each), at HALF the limit; else today's three pairs and rule | `InsightContextBuilder:189`, `RequestNameLimits:23`, and one for `excessBelowHashedMap` (`WideRowRunSameHashSpec` R1) |
| DefaultReadHeap (46->8) | no sampling without `HELIO_MEASURE=1`; pick the worst page by estimate, so that check stays real | `SourceReadLimits:80` 82->90 |
| BigQueryReadHeap (23->?) | without the flag only GC, sampler and readings are skipped; every build, `parseSchema` and `row` call and its assertion stays, and two always-run assertions are added: 10,000 fields, 301 levels deep | `parseSchema` drops nested fields; `BigQueryRowEstimate:24` in the margin spec |
| OutputHistoryCostMeasurement (4.5->2) | one sample, no warm-up without the flag | fixture passes no history |
| WebhookAutoRunPileup (74->40) | steps of 4 s, still under the 5 s debounce | `DebounceDeliveryOps:58` |
| WideSchemaStepClaim (23->12) | both 10 s waits share one full pool | `StoredSchemaLists:83` |
| SourceRowsSampleBusy (22->12) | the two waits overlap | `SourceReadLimits:223` 10->22 |
| WebhookIngestCapacity (30->20) | the preview wait overlaps the stalled sender only | `SourceWebhookOps:39` |
| WebhookIngestBounds 408 test (10->0) | its "under 15 s" and "next delivery 200" checks move to the Capacity test of the same request first | `WebhookIngestSettings:32` 10->16 |
| OutputHistoryBatchedThin (44->~25) | all 216 comparisons stay; seed and reference result once per (trial, protected) and restore by copy | `HistoryThinBatching:105` |
| AutoRunTwoInstanceDeadline (38->8) | the 5 trials run side by side | `PipelineAutoRunDebounceRepository:144` |
| DraftPreviewLimiterAuth (17->4) | limit 7, not 120, in the rate-limit case only | `ApiRoutesCoreWiring:195` +1 |
| RestRowShapeCorners (22->15) | no warm-up pass; one repeat only when the time bound is missed | `RestRowShape:82` |

Not edited: `WebhookAutoRunStreamSpec` (a 4 s step breaks two tests) and `ValueKeyedDifferentialSpec` (its random cases are
the check). Lines are pointers, to be checked. Every fault must hit the branch the test exists for, and it must be shown red
on the shortened test. A test that turns out weaker than planned, or flaky, goes back to its old form.
Cases that run together use one shared helper. Contract: same test names and count as before; the first test of a group
starts its cases on daemon threads, at most 6 at once; each `in` waits for its own case and rethrows its failure; a case
that never ends fails its own test; each case is timed from its own start. The helper gets a small spec: one failing and
one never-ending case each turn exactly their own test red. The three specs run 5 times in a row with a second heavy JVM
beside them, as on a CI leg. BatchedThin asserts the row count after each restore. AutoRunTwoInstance: one tick claims
every due pipeline, so each trial must still race its own wake against a tick; if it can't, the trials stay serial and
go from 5 to 2 only if the exclusivity test in the same file is shown red on the fault.

**D4 sbt hang self-test.** It moves from the last `backend` leg to `backend-compile`, after the hand-off upload and the cache saves, with a step timeout. It can't
stay in `backend`: a reused `main` run skips that job, so after a PR that skipped it nobody would run it
(docs/ci-main-reuse.md). `backend-compile` always runs and may read the event. A new step runs
`scripts/ci-sbt-selftest-needed.mjs`: `run=true` unless the event is `pull_request` AND `git diff --no-renames -z` between
the merge commit's first parent and HEAD (checkout with `fetch-depth: 2`) gives a non-empty list without a covered file. The
self-test step runs when the output is not `false`. Covered: `scripts/ci-sbt.sh`, `scripts/ci-sbt.selftest.mjs`,
`scripts/ci-sbt-selftest/`, `scripts/lib/ci-sbt-diag.sh`, `scripts/e2e-backend.sh`, the needed-script, root `package.json` (it defines the command) and `ci.yml`. A
selftest checks that every script the self-test starts or sources is covered. Cost: 45 s on a main run's compile stage,
so the backend legs start 45 s later there; the e2e legs, which end later than backend, set the run's length (to confirm
in the evidence from recent runs). Job bound: measured worst 730 s + 45 s < 900 s. `check-ci-backend-selftest-leg.mjs`
changes from "last leg" to: the step is in a job of `KEPT_JOBS` (`ci-main-reuse/verdict.mjs`), its condition is exactly the
wiring above, and `max-parallel` equals the legs.

**D5 DatabaseConnectionTimeoutSpec.** Load the real config, override only url, user and password (to a local dead
address), build both pools through `forConfig` and read the pool's own connection timeout: 5000 for `helio.db` and for
`helio.db.privileged`. No waiting. Faults: delete `application.conf:115`; delete `:161`. The failure text never prints
the config.

**D6 Finished migrations.** Bodies were read. The owner approved the 16 classes in general. Criterion for a further yes per
class: it asserts that a user's stored rows or settings survive or are deleted, or it is about sign-in, access (RLS
included) or a security setting. "Live part first" = moved to a spec at the current schema and shown red there.

| Class | Subject | Owner's yes per class | Live part first |
| --- | --- | --- | --- |
| V96, V114, SoftenAppearancePresets, PipelineOnlyPanelBinding | one-time rewrite of stored type names, sign-up events, board colours, panel bindings | general approval, see removal-approvals.md | none |
| V98PipelineRootsGuard | abort on bad data | yes, relayed by the driver 2026-12-27 | four CHECK constraints -> `MultiRootIsolationSpec` |
| V119OwnerFkGuard, V119OwnerFkCleanup | cleanup of rows without an owner | yes, same | none (`DataSourceReferenceGuard*Spec`, `V119OwnerFkMigrationSpec` stay) |
| SqlSourcesTlsModeGrandfather | TLS setting of old sources | yes, same | none (`SqlTlsSpec:94`; HEL-2281's tests don't use the class) |
| V98PipelineRootsMigration | roots backfill, access | yes, see removal-approvals.md | grantee RLS test plus the UPDATE its title promised -> `PipelineSharingAclSpec` |
| V148 | sign-in email | yes, see removal-approvals.md | raw case-variant insert refused by the index -> `AuthServiceSpec` |
| V106, DatasetRowsReader, V123 | stored rows, live layout items | yes, see removal-approvals.md | none |
| V117, V118 | output settings | yes, see removal-approvals.md | audit tables: policy `false`, privileged SELECT -> `PipelineRootWriteGrantsSpec` |
| V94OutputsMigration | panels to outputs | yes, see removal-approvals.md | `panels.kind` NOT NULL -> a spec at the current schema |

All 16 are approved (`removal-approvals.md`, 2026-12-27, after the design review).
`V94OutputsMigrationDataAndRlsSpec`, `V94OutputsMigrationTrunkOrderSpec`,
`V119OwnerFkMigrationSpec` and `hel1410-v118-expected-configs.json` (a frontend test reads it) stay.
Moved checks are shown red with a temporary, uncommitted migration that drops the policy, index or grant.
`FlywayNonSuperuserMigrationSpec` stays. Applied migration files are never edited, comments included. Comments in kept files
that name a removed class are reworded; unused support files and members go.

**D7 Commit hook.** Order becomes: always-run checks (`check:repo-integrity`, `check:spec-structure`, `check:openspec`,
`check:no-credential-leak`: `check:openspec` and `check:no-credential-leak` read the report files; the other two do not,
and stay in front because they are cheap and look at the repository and the specs), then
`if [ "$(node scripts/precommit-scope.mjs)" = "reports-only" ]; then echo ...; exit 0; fi`, then all other checks, unchanged.
Any crash or other output runs everything. The scope script reads `git diff --cached --name-only --no-renames -z HEAD` with the
hook's own git environment, so `commit -a` and partial commits use the right index. Amend: git gives a pre-commit hook no sign of an amend, and HEAD
is then the commit being replaced, so amending a code commit with a report skips the code checks. Accepted: the skip
means "this commit changes no code compared with HEAD"; HEAD's code was checked when it was committed, a second report
commit on top is the same situation, and CI runs everything. The alternative, looking at HEAD's own change too, would run
everything for the first report after each code commit, which is the case this item exists for. Reports-only needs: a non-empty list, no
merge in progress, every path under `openspec/changes/` with an extension on a short list (md, txt, json, jsonl, yaml, yml,
csv, tsv, log, png, diff, patch). `format:check` is not kept: `.prettierignore` excludes `openspec`, so it can't see these
files (the brief assumed it did). To verify, not assume: which hook checks open a path under `openspec/changes/`.
The parity guard allows only these hook lines, comments aside: `set -e` (required, before the first check),
`npm run <name>` or `npm test`, and the one block of that exact scope line, echo lines, `exit 0` and `fi`, with the
always-run checks before it. An allow-list, because a check can be skipped in too many ways to name.

## Gate-Chain Implications Checklist

- **What does it execute?** `scripts/precommit-scope.mjs`: one read-only `git diff --cached` and one look for `MERGE_HEAD`.
- **What environment does it inherit, and from where?** Git's hook environment (`GIT_INDEX_FILE`, `GIT_DIR`), on purpose:
  the staged list must come from the index being committed. It starts no other program and prints no variable.
- **Does it write anything outside its own sandbox?** No. Its selftest builds repositories in a temp dir, with
  `gitChildEnv` so that the hook's `GIT_DIR` can't reach them, and runs in CI, not in the hook.
- **Does it behave differently from a linked worktree than from a main checkout?** No: git resolves index and `MERGE_HEAD`
  (`git rev-parse --git-path`). Tested in both.
- **What happens on its first run?** With no HEAD commit git fails, so every check runs.

## Risks / Trade-offs

- [Overlapping waits flake on a slow runner] -> groups of 6 at most, unchanged bounds, repeated runs under load.
- [A skipped hook check hides a fault until CI] -> only for report files, and CI runs everything.
- [PR #1596 changes the same CI lines to six legs] -> merge main once before the final review; re-check D4 then.
- [An amend, or a report commit on top of a `git commit -n`, leaves unchecked code to CI] -> stated in the hook's comment.
- [Reports are scanned by tests that read openspec/] -> CI still runs them.

## Planner Notes

- Self-approved: history thinning keeps all 216 comparisons (it is a data-loss test); the audit's cut to 54 is not taken.
- Backend weights are regenerated only if the shard headroom check asks. Stale rows are left if the build ignores them.
