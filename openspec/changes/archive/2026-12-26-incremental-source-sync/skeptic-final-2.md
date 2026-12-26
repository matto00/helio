## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed `629a256c8da73218154cdc81cc18c3b63ee734b4` against live base `92dcc42bf` (origin/main, fetched, no newer commits). Ports 6038 / 8945,
database `helio_hel606`, `webhookSource=owner`.

### What I verified (with evidence)

- **Round 1's change request is resolved.** The sample now answers the exact number held and `truncated` only above 1,000 rows, for sources with
  dropped rows too. The pipeline page's card reads "first 1,000 of 10,000 rows". Its three notes are also done.
- **AC 2, 3 (append and cap).** A model test through the real routes: five sources (small, wide, long-text, nested and mixed rows), 14 deliveries
  of random size each. After every accepted delivery I compared the stored rows, bytes, price, dropped count and preview with the model. Every
  fourth delivery I compared a run and a sample as well. 0 mismatches:

  | rows | sent | held at the end | read claim, MiB |
  | --- | --- | --- | --- |
  | small | 39,244 | 10,000 | 14 |
  | wide (150 fields) | 3,656 | 2,081 (memory limit) | 126 |
  | long text | 2,867 | 2,867 | 71 |
  | nested | 26,537 | 10,000 | 27 |
  | mixed | 12,300 | 10,000 | 36 |

  What is held is always the newest rows, ending with the last one sent. No delivery was left without a price or an armed run.
- **AC 1, 4, 6 (mode, switch, columns).** Six rows read as a map, switched to `incremental`, then a single event: every row reads at the same path.
  Switched back: rows stay, and the next delivery leaves only its own columns and no state row. A type clash, a null first, and a scalar and an
  object at one path all merge and read back. Objects keyed by ids stop at 1,000 columns with the `422`, and the source still previews. Bad
  `syncMode` values and other keys answer `400`.
- **AC 5 (concurrency).** Eight deliveries racing a delete of the source: no payload or state row remains. The race, switch, redo and trim specs pass.
  I read the store code: the write is one transaction under the source lock, and the read is one statement.
- **AC 7 and the page.** Screenshots of the source page, confirmation, form and pipeline page, dark at 1280 and light at 390. They match the token
  section beside them, use the shared components and do not scroll sideways. Escape closes the confirmation and returns focus to the button.
  - `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/e2e-evidence/HEL-606/skeptic2-stored-dark-1280.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/e2e-evidence/HEL-606/skeptic2-confirm-light-390.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-606/evidence/e2e-evidence/HEL-606/skeptic2-pipe-dark-1280.png`
- **AC 8 (`measurements.md`).** I compared its tables with the `MEASURE` lines of `measure.txt` and `measure-sources.txt` and redid the conversions
  (194 MiB, 3,168 MiB, 291 GiB, 47 GiB). They agree. The auto-run statement matches `PipelineCostEstimator` (over 10,000 rows, last run's output
  first). The recommendation follows from the figures. I did not repeat the measurement itself.
- **AC 9.** V172 adds only what this change uses. V172 is free on `origin/main`; V171 is not there yet.
- **Gates I ran on this head.**

  | Gate | Result |
  | --- | --- |
  | `WebhookIncremental*`, `StoredRowsPriceSpec`, `V172*`, source sample and `RlsPolicyGuardSpec` | 18 suites, 260 passed, 0 failed |
  | `hel606-incremental-sync`, `hel604-webhook-source` | 6 of 6 passed |
  | Frontend Jest, webhook, run history and spine files | 46 suites, 334 passed |
  | `check:openspec`, `check:schemas`, `openspec validate --strict` | pass |

  I relied on others for the rest. The evaluator's log for `09526dc5a` shows 2,458 backend tests passed and 0 failed. The executor's status file
  shows 8 full backend shards exiting 0. Since `09526dc5a` the only change outside `openspec/` is one optional type field in helio-mcp.
- **Mutations.** Nine are listed in `mutations.md`, each with a recorded output file. I did not repeat them.

### Verdict: CONFIRM

### Non-blocking notes

- The two console errors on the pipeline page are the `404` for a pipeline without a schedule. One `429` was caused by my own test traffic.
- V172 merges before or after V171: re-check the migration numbers on `origin/main` right before the merge, as already planned.

Servers stopped with `stop-servers.sh`. My user was deleted by exact id; no source, pipeline, payload or state row is left in the lane database.
