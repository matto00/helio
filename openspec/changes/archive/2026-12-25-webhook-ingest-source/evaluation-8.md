## Evaluation Report — EVAL_CYCLES=2 (evaluation-8.md)

Reviewed `7882c7bc0f00d7bdc2cad8530903ab10734a32f6` (PR #1584) against live base `d398d6561446ca3c7d00fd19c2314d32dede6811`. Scope: the one commit
since evaluation-7, which answers its change request.

### Phase 1: Spec Review — PASS
- The spec's promise now holds: every body that failed a run in evaluation-7 is a fixed `422`, and the earlier rows still preview and run.
- The bounds list, a new scenario and the api-contract skill name the limit and the reason a small body can pass it. V170 is still free.
- One row of the archived design's D12 table is wrong (Output history, below). It describes code this change does not touch.

### Phase 2: Code Review — PASS

**The fix.** `fitsARun` uses the engine's own flattening, measure and constant, with the `mapPaths` of the same pass that counted the columns. It
flattens inside `exists`, so one flattened row is alive at a time and the first too-wide row ends the walk.

**I reran the full attack of evaluation-7:** 146 bodies followed through preview, run and Output. 119 accepted, 27 refused, **0 broken** (it was 9). A
row of exactly 2,000,000 characters runs; one character more is refused. The 10 KB case stays accepted at a 2,210-character name and is refused at 2,400.

**D12 against the code, tested live where I could:**

| Claim | Finding |
| --- | --- |
| Dearest rows claim fits the rows pool | True: two rows of digits, 2 MiB, previews and runs |
| A stored string past the step text cap runs | True: two strings of 1 MiB |
| 10,000 rows, and 1,000 sparse columns | True: preview, sample, list, analyze, run, Output |
| 10,000 rows are not over the auto-run limit | True: the auto-run started by itself and succeeded |
| At most a few million name characters | True: three bodies built to flatten to 6 to 18 million were each refused by the shared 4 MiB limit on repeated names |
| Finished-run cells and live cells | True by arithmetic and by reading; no 2 MiB body came near them |
| **Output history "truncates, never fails"** | **Wrong.** See below |
| Draft preview's 4 MiB request cap | True, and right to accept. See below |

I found no missing limit that a run or a preview applies. The table leaves out the source `sample` route; it reads through the same path as
preview, with a cap of 1,000 rows, and answered `200` for every accepted case.

**The draft preview exception is right to accept.** A 276 KB body of long parent names gives a 5.1 MB sample, so an editor's request could pass 4 MiB
and get the usual `413`. The same delivery previews, and the saved pipeline ran. Refusing it would turn away data that runs, which the driver's rule forbids, and any
source kind with long names meets the same cap.

**Output history: a real fault, but older than this change.** A run whose Output holds a number of magnitude 1e100 or more, or below about 1e-100, leaves
`GET /api/outputs/:id/history` answering `500`. The summary is `jsonb`, which writes such a number out in full, and `OutputRepository.scala:292` parses it with
spray's default limit of 100 characters.
- With a webhook source: `1e99` is fine; `1e120`, `1.5e300`, `1e-120` and `5e-324` fail. The delivery, preview, run and Output rows all work. The
  history **stays broken after a good delivery and run**, because the stored point remains.
- **Not caused here:** a dataset source with a `compute` step (`v * v` on `1e60`) does the same, in code this branch does not change.
- So it does not break this ticket's spec, and refusing such numbers at ingest would be wrong: they run. It should be fixed where it is parsed, with the
  400-character setting `NodeSnapshotRepository` already uses. `NodePayloadHistoryRepository.scala:156` parses stored rows with the same default; I only read that one.

**Reservation and cost.** Backend capped at 1,536 MB, production's heap. 48 deliveries at once, live heap after forced full collections:

| Body | One at a time, median | 48 at once | Peak live heap |
| --- | --- | --- | --- |
| 10,000 rows of 20 fields | 261 ms | 33 stored, 15 busy | 718 MiB |
| 10,000 rows of 18 nested fields | 322 ms | 28 stored, 20 busy | 848 MiB |
| 2 MiB of rows with 500 nested fields | 536 ms | 19 stored, 29 busy | 756 MiB |
| One string of 2,000,000, one character outside Latin-1 | 70 ms | all stored | 526 MiB |
| One string too wide | 19 ms | all `422` | 458 MiB |

No out-of-memory error, and the server was healthy afterwards. These are times for the whole request, with full collections running only in the concurrent part; I did not
isolate the width check. The higher claim costs capacity: 139 ordinary deliveries at once instead of 188, still far more than the per-source limits allow in practice.

**The two changed tests still prove what they did.** `WebhookIngestChunkSpec` sends exactly the same byte counts and chunk sizes, split over two rows.
`WebhookDensestDeliverySpec` still stores the densest body through pools of the production sizes, now also runs it, and keeps the one-row form as a `422` that releases everything.
The round-trip spec now mixes in wide rows and requires both outcomes (2 accepted, 4 refused in my run).

| Gate, run by me on this commit | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `*Webhook*`, `api.routes.sources`, `services.sources` | 1,326 passed |
| `domain.engine` | 2,168 passed |
| e2e `hel604-webhook-source` | 4 passed |

PR CI on this head: when I finished, one backend leg, nine e2e legs and `frontend` were still running, and nothing had failed.

### Phase 3: UI Review — PASS
No frontend file changed; the `hel604` e2e passes. Servers are stopped, test users deleted, and the server log held no token.

### Overall: PASS

This is a verdict on the change, not permission to merge.

### Non-blocking Suggestions
- **Follow-up, BUG, minor to medium, already on main:** Output history answers `500` for good once a point holds a number past about 1e100 or below 1e-100.
  It is a one-line parser setting in `OutputRepository` (and probably `NodePayloadHistoryRepository`) plus a test. If the branch gets another
  commit for any reason, fixing it there is cheap and would make D12 true.
- D12, "Output history summary" row: it says "Truncates, never fails". Correct it, or let the fix above make it true.
