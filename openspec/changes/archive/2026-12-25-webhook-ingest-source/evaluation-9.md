## Evaluation Report — EVAL_CYCLES=2 (evaluation-9.md)

Reviewed `113ebd5232d33c964a78e3e4eb4139637ff1824b` (PR #1584) against live base `d398d6561446ca3c7d00fd19c2314d32dede6811`. Scope: the one commit
since evaluation-8.

**PR CI is red on this head:** `backend (0)` was stopped by its 840 s deadline with no failing test. See "The CI leg" below. The PR cannot merge until that is settled.

### Phase 1: Spec Review — PASS
- The Output history fault is fixed, and D12 now says so. V170 is still free.
- **D12 is correct in every row, as far as I could test or trace.** The rows wrong or silent before are now right: the summary truncates, and history and payload
  reading use the shared setting. The `sample` route is still not listed; it reads through preview's path.

### Phase 2: Code Review — PASS

**Do the changed readers behave differently for data they could already read? No.** The only difference is the longest number accepted, 400 characters
instead of 100. Snapshots already had 400, so nothing changes there. Text that parsed before parses to the same value.

**Is 400 enough for each store?**

| Store | What writes the numbers | Enough? |
| --- | --- | --- |
| Snapshots, payload history | Run rows: doubles | Yes |
| Output history summary | `OutputSummaryReducer`: doubles, infinities as null | Yes |
| Alert values, insight citations | Doubles in the code | Yes |
| Dataset rows written by a run | Doubles | Yes |
| Dataset rows typed by a user | Any JSON number | Up to a double's range. `1e500` still fails: HEL-2270, out of scope |
| Alert thresholds | Any JSON number the user sends | Up to a double's range. See the follow-up below |

**Live, through a webhook source:** `1e150`, `1e-150`, `1.7976931348623157e308`, `5e-324`, and two negative ones near the longest form a double has. Each came back with the
right value from preview, run, the rows and history of a table, a metric and a chart Output, the stored payload, an alert rule and an alert it raised. All six show in
dashboard panels in the browser, with no console error or failed request.
**Through a dataset source:** the same values work in preview, rows, append, aggregate, run and list.

**The addition: no delivered decimal reaches a JSONB column unchanged.**
- *Code:* `PipelineRowJson.jsValueToAny` is the only way a delivered number enters a row, and it returns a `Double`. Arrays and maps become strings. I found no step that puts a
  `BigDecimal` into a row; `WindowRolling` uses one to add up and returns a double.
- *Probe:* pi to 50 decimals, a 95-digit number, `1e1000`, `1e-1000` and a 90-digit number with `e200`, also nested in an object, an array and a map, went through `compute`, `cast`, `sort` and `upsertsource`.
  In the raw stored text no number outside a string had more than **17 significant digits** or 290 characters, in `node_snapshots`, `node_payload_history`,
  `output_snapshot_history`, `alert_events` and the `dataset_rows` the write-back made. Arrays and maps were strings, and `1e1000` was null.
- *Insights:* read in the code only. No model runs here, so no citation row was written; the record's number is an `Option[Double]`.

**The readers left alone:** I went through every other default parse of stored text. They hold configs, layouts, schemas, tokens and journals, not values a run computed.

**The weights file is sound.** 22 rows added and none changed, two columns, sorted, no duplicates, and every name is a real suite. The build's own check that every suite is in
exactly one shard ran for all four shards and passed. Each leg now carries about the same weight.

| Gate, run by me on this commit | Result |
| --- | --- |
| `lint`, `format:check`, `typecheck`, `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `*Webhook*`, `api.routes.sources`, `services.sources` (datasets included) | 1,331 passed |
| Alerts, insights, history, `infrastructure.persistence` | 1,581 passed |
| `services.pipelines`, Output and history pipeline routes | 1,303 passed |
| e2e `hel604-webhook-source` | 4 passed |

**The CI leg.** Legs 1 to 3 passed (4,674, 3,720 and 3,959 tests) in 590, 721 and 654 s. Leg 0 was still working through suites when the deadline came: 320 had reported, the longest gap between two was 31 s, and none had failed.
So it was slow, not hung.
- **It is the second head in a row:** leg 1 of `7882c7bc0` failed too, after 929 s of job time. The lane's rule allows one rerun and asks that a second occurrence go to the driver.
- **The weights could not fix this.** They spread the work evenly, and it is even now. But main's own legs already take up to 894 s of job time, so there is little room, and this change adds
  about 249 s of tests over four legs, roughly 62 s each. `WebhookAutoRunPileupSpec` alone is 86 s of that.
- A rerun may well pass, but the next PRs will meet the same limit.

### Phase 3: UI Review — PASS
No frontend file changed. Panels were checked in the browser as above. Servers are stopped, test users deleted, and the server log held no token.

### Overall: PASS

This is a verdict on the change, not permission to merge. The red CI leg has to be settled first.

### Non-blocking Suggestions
- **For the driver, now:** choose how to handle the leg: the one rerun; or make room, by shortening `WebhookAutoRunPileupSpec`, adding a fifth backend leg, or raising the deadline. The first of those three is in this
  PR's own files; the other two change shared CI.
- **Follow-up, BUG, minor, same kind as HEL-2270:** an alert rule created with a threshold past a double (`1e500`) is accepted, and then `GET /api/alert-rules` answers `500` for that user's whole list. Only the
  user can do it, to their own account. It fits in HEL-2270.
