## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: a9348459dd83e1f0f84309683e5b53fd1a1f4a23. Live base: 4d3988e12b438b0486e7216ebd26f565c5e656e9 (current `origin/main`).
Between the evaluator's commit (d473517c6) and this one only HEL-2251's test and openspec files arrived.

### What I verified (with evidence)

Evidence folder: `/home/matt/Development/helio/.concertino/runs/HEL-2252/evidence/.concertino/scratch/HEL-2252/skeptic/` (called EV below).

**No path past the flag, from the code.**
- `insertWithCredential` for BigQuery is called only by `createBigQuery`, behind `whenOn`. Every other source insert builds a REST, SQL, dataset
  or file source. Inline pipeline and proposal roots accept only csv, dataset, rest_api and sql.
- Production builds one `BigQueryConnectorDriver` (`ApiRoutesPipelineWiring.scala:100`). Every public read method ends in `withReader`, and the gate
  there runs before the key load, the token and the reader. A driver with no gate refuses.
- The source owner's id reaches the gate on every stored read, so an owner-tier viewer cannot read a free user's source.
- Nothing tracked in `infra/` or `.github/` sets `HELIO_FEATURE_FLAGS`. I did not look at production's settings.

**Attacks on a running backend with the flag off** (`EV/probe-off-free.txt`, `EV/probe-off-owner.txt`; the script is `EV/probe.cjs`). I ran them as a
free user and as an owner-tier user; the answers were the same. The stored source named a credential that does not exist, so no request could reach Google.

| Attack | Answer |
| --- | --- |
| create, infer, test with a bad key | `403 FEATURE_OFF`, no source or credential stored |
| `type` as `BigQuery`, `BIGQUERY`, ` bigquery` | `400` |
| BigQuery as an inline pipeline root, or in apply-proposal | `400` |
| `type: bigquery` on `POST /api/data-sources` | makes an empty dataset; that route ignores `type`, as it did before |
| preview, refresh, sample | `422` with the turned-off message |
| config edit, alone or together with a rename | `403`, stored row unchanged (md5) |
| Output preview, dry run and run: BigQuery as the only root, as the second of two roots, and as a union's second source | `422` with the message |
| scheduled run through the real scheduler tick | run recorded `failed`, trigger `scheduled`, with the message; the schedule stays enabled |
| stored `node_snapshots` rows and Outputs after all of the above | unchanged in all three pipelines |
| rename | `200` |
| delete while pipelines use it | `409`, the existing reference check; `BigQueryFlagRoutesSpec` deletes an unreferenced source with the flag off |

**Acceptance criteria.**
1. Flag declared with `onFor = Set()`: `FeatureFlags.scala:42`. `/me` answered `false` for both tiers.
2. Tile, create, infer, test, config edit and reads: the table above, plus `ConnectorBrandRegistry.scala:34` and `brandForms.ts:28`.
3. Data kept and curated message: the table above. `BigQueryFlagRunSpec` answers different rows after the flag goes off, so a leaked read would show.
4. Readiness check: `FeatureFlagWiring.scala:29`, tested in `BigQueryRegistrationSpec`.
5. MCP: the tools relay the backend's `403` after one request. Both helio-mcp BigQuery suites pass (9 of 9).
6. Red first: `red-run/backend-gates.txt` holds 17 assertion failures, one or more per gated path. `mutation-07` fails the 422 route case as claimed.
7. No migration in the diff.

**Gates I ran on this commit.**

| Gate | Result |
| --- | --- |
| backend: BigQuery, flag, gcs, config-edit, brand and read-limit specs (`EV/sbt.txt`) | 394 passed, 0 failed |
| full frontend jest (my pattern matched the worktree path, so everything ran) | 1376 suites, 13771 tests, all pass |
| lint, format check, frontend typecheck, `openspec validate --strict` | pass |
| Playwright hel527, hel2181, hel2216, hel2225, with the flags on for the owner tier (`EV/e2e.txt`) | 16 of 16 pass |

I did not repeat the full backend suite; the evaluator's run covers it, and only test files changed after it.

**UI.** I looked at the picker in light and dark at 1440 and 390 px.
- Flag off: 7 tiles, and the incomplete last row looks normal. A DOM observer running from page start saw no BigQuery tile at any moment.
  No console errors.
- Flag on for the owner tier: BigQuery sits after Image and opens its own form, unchanged. A free user on the same backend sees 7 tiles.
- An existing source keeps its page, its BigQuery label and its schema. The refresh refusal shows in the page's normal error style (evaluator's
  screenshot, which I opened).
- Shots: `EV/off-picker-light-1440.png`, `EV/on-form-dark-390.png`.

### Verdict: CONFIRM

### Non-blocking notes
- `EngineSourceLoadOps.scala:143`: `withRowCap(b){ cap` lost a space; `gcs` below it still has one.
- `SourceBigQueryOps.scala:7-8`: the two new imports are out of order.
- `FeatureFlagWiring.scala:29`: the new entry breaks the `->` alignment of the two lines above it.
- The source page still offers Preview and Refresh while the flag is off, and each answers with the message. `gcs` does the same, so I do not ask for a change.
- My probe users (`hel2252-sk*@example.test`) are still in the lane DB `helio_hel2252`, which Delivery drops.
