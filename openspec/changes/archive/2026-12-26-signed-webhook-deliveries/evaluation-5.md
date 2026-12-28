## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

The batch of HEL-2271, HEL-2263 and HEL-2272 at `cdce2fcaa024e31f68e3dfb44cf953eb9489943d`, against `origin/main` `0c5db38ae` (contained in the
branch, also at the end of this review). Main ends at V172, so V173 and V174 are free and in order.

Nothing is wrong that must be fixed. All three tickets can stay in the batch.

### Phase 1: Spec Review — PASS

#### HEL-2271 (signed webhooks)

| Requirement | On the combined code |
| --- | --- |
| 1 GitHub and Stripe connect directly | yes: both e2e flows in the `e2e-batch` record, and my own signed deliveries |
| 2 raw body, constant time, one `401` | yes: my timing run at 2 MiB gives medians of 2.77 to 2.85 ms for an existing, other-service, token and unknown target |
| 3 secret encrypted, never shown again | yes: code unchanged since evaluation 4; no secret in the backend log of this session |
| 4 old Stripe time refused, replays stated | yes: unchanged; the README now covers `incremental` mode too |
| 5 ping answered, no rows | yes: unchanged, covered by the backend suite |
| 6 source page and form | yes, see Phase 3 |
| 7 token webhooks as before, flag off | yes: no HEL-604 or HEL-606 spec file differs from main; no tier default changed |
| 8 one scheme entry per later service | yes |

- **Evaluation 4's change request is resolved.** The pressed option now has `--app-surface-soft` behind it: `rgb(239,236,230)` on white in light,
  `rgb(22,21,20)` on `rgb(38,35,32)` in dark, for both choices. The spec measures the contrast in both themes, and its red run is recorded.
- **The empty delivery** now reads "Received <time>, no rows." I sent an empty, a filled and an empty delivery: no rows, stored, no rows. The page tells
  them apart by comparing two times the server writes together; a backend test holds that pair.

#### HEL-2263 (CI groups)

| Requirement | On the combined code |
| --- | --- |
| OWNER: 17 browser groups, six backend groups | yes: `ci.yml` lists and `max-parallel` agree, both specs say the same |
| AC1 backend weights from finished main runs, even split | yes: I regenerated the table from the recorded reports, byte-identical |
| AC2 every browser spec has a weight, cautious default | yes: regenerated from 59 runs with my own test list, byte-identical; nothing defaulted or stale |
| AC3 workflow and both specs together | yes |
| AC4 one place for the count, with a check | yes: `check:ci-sbt-guard`, its selftest and the shard selftest (31 cases) pass |
| AC5 record of HEL-2152 extended | yes, `profile.md` unchanged |
| five main runs after the change | still to come, as the ticket says |

- **Headroom.** `judge6` on the committed table gives the recorded output exactly: heaviest group 0.7% over the mean, slowest step 591 s median and 713 s
  maximum over 41 replayed runs, 1 of them over 700 s, none over 840 s. The budget is 5% and 840 s.
- **Browser plan.** 17 legs of 1453 to 1456 s, identical to `batch-plan-17-r8.txt`.
- One backend suite, `WebhookSignedSyncModeSpec`, has no row yet and takes the default, as the record says.

#### HEL-2272 (saved rows)

| Requirement | On the combined code |
| --- | --- |
| 1 each delete also removes unreadable saved rows, same transaction | yes: my probe below |
| 2 a running run cannot bring them back | yes: `replaceForOutputs` is the only production writer; in my probe one run hit exactly this case and logged that it wrote nothing |
| 3 rows still read are kept | yes: the other root's Output kept its rows in all 18 rounds |
| 4 tests under a non-superuser role | yes: its suites are in the full backend run |
| OWNER: Undo shows "not run yet" | yes: 0 items, `materialized: false`, and "No saved data yet. Save & run to populate it." in both themes |

Compared with the reviewed branch (`279c4c624`), only `WorkspaceTeardownRepository.scala` and `PipelineRunService.scala` differ, by HEL-2271's lines and main's.

#### Effects between the tickets and with main

- **Delete paths.** A source delete and a teardown take the source row, the panels, then the pipelines `FOR UPDATE` (HEL-2272), then delete the signing
  secret (HEL-2271), then the source. The secret's rows come after every definition lock, so the lock order holds.
- **My probe** (18 rounds, running app): a signed `incremental` source feeds one of two roots. While a run and signed deliveries were in flight I deleted an
  Output, a step or the root, then for the root also the source. All 54 deliveries, 36 runs and 24 deletes succeeded, 0 saved rows were left on a node
  without an Output, 0 secrets were left, and the log has no deadlock and no ERROR.
  `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/eval5/probe.txt`. The executor's recorded probe covers teardown.
- **HEL-2294's reuse rule** reads its job list from `ci.yml`. On this tree it expects 32 jobs, with `backend (0)` to `(5)` and 17 browser legs. Its
  selftest passes (131). This PR changes `.github/` and `scripts/`, so its own merge gets a full run on main, which is the first real measurement of six groups.
- **Weight data.** Reused main runs have no reports; `e2e/README.md` and `docs/ci-main-reuse.md` say to take the linked PR run.
- **HEL-2283** adds no path that deletes an Output and no backend suite. Its new browser spec has a measured weight (236 s).
- **Guards.** The RLS guard lists the V173 table; V174 adds no table. The snapshot writer guard is in the full run.

### Phase 2: Code Review — PASS

**Reuse of recorded runs.** `gate-run.sh check` says REUSE for lint and Jest on this commit. For the backend it says RUN, because the key covers every
tracked file. I judge the reuse of the `e9aad0abc` backend run right: the only later changes are two frontend packages and one `helio-mcp`
package. No backend file, workflow or shared fixture changed. I read the logs; every recorded hash matches its log.

| Gate | Result | Source |
| --- | --- | --- |
| backend, 12 of 12 shards | 16,516 tests, 0 failed, 0 aborted; all 1,553 declared suites ran | record on `e9aad0abc` |
| Jest | 1,431 + 14,128 passed | record on this commit |
| lint, typecheck, format, build, e2e types, mcp types and pack | pass | records on this commit |
| Playwright: `hel2271`, `hel604`, `hel606`, `hel2283`, `hel1774` settings | 33 passed | record on this commit |
| the other check scripts | pass | records on `e9aad0abc`; their inputs did not change |
| spot check: `selftest:ci-main-reuse` | 131 passed | my run |
| `check:ci-sbt-guard` and selftest, `check:e2e-shard:selftest`, `check:state-contrast:selftest`, openspec, migration versions | pass | my runs |

One record, `check-state-contrast-selftest`, has no code key and so proves nothing; I ran it again and it passes.

**Test rules.** Since they came into force the batch has extended one existing browser test with a colour check, in both themes as the rules allow, and
added no browser file. The rest of `hel2271-signed-webhook.spec.ts` (51 s locally) is older than the rules. Issues: none.

### Phase 3: UI Review — PASS

In the running app, dark and light, with the app's own theme setting:

- HEL-2271: the form and a signed page at 1280 and 390 px. No option passes its control, the pressed option is clearly visible, no console errors.
- HEL-2272: remove a step with an Output, save and run, Undo, at 1440 px. Messages and the live column are as the spec says. The console errors were the
  `422` and `500` the script provokes, and a `404` "Pipeline schedule not found" that the page gets for a pipeline without a schedule. No file of this
  batch touches that call.

### Overall: PASS

### Non-blocking Suggestions

1. **PR text (HEL-2271; document only, small).** PR #1596 still describes HEL-2271 alone, at `bf6f2d206`, with ten shards and "do not merge before V171 and
   V172". It must describe the three tickets and these results when the batch is pushed.
2. **HEL-2271, from reading the code, not reproduced.** A password reset deletes ingest tokens first and signing secrets second. A tagged teardown deletes signing
   secrets first, and tokens go with the sources. If both run at the same moment for one account with both kinds of source, Postgres could end one of them as a
   deadlock. It would roll back whole and could be repeated. Deleting the secrets first in the reset would remove the case. MINOR.
3. **HEL-2263.** Two of the runs behind the browser weights have a leg that is green only on attempt 2. The record says so; the spec's rule about incomplete
   runs still does not name the attempt (its evaluation 2 said this too). MINOR.
