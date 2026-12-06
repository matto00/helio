## Evaluation Report — Cycle 4 (evaluation-4.md)

Reviewed HEAD 790e434f668b4650f3c81f5ee9125da95600ccce, the cycle-4 commit on top of e033d43fc. The live base is
17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. A fresh fetch shows origin/main is still 17e458bdb, so there is nothing to merge. The change is
backend only: no `frontend/**` diff. I judged it against standing constraint [C3] (owner ruling C, 2026-12-06T10:03Z).

### Gates

I ran these on HEAD myself (lane DB, `nice -n 19 sbt -J-Xmx3g`, sequential shards). Every shard reported hel1468-guard failed=0. Logs are in
`/home/matt/Development/helio/.concertino/scratch/HEL-1987/eval4/`.

| Shard | Passed | Failed |
|---|---:|---:|
| SourceRows* + read-limit suites + DraftPreview + SampleBusy | 365 | 0 |
| `com.helio.domain.*` (includes the 2 new latch cases) | 4378 | 0 |
| `services.pipelines.*` + `services.sources.*` | 1460 | 0 |
| `api.routes.sources.*` | 243 | 0 |
| `api.routes.pipelines.*` | 1141 | 0 |

- `npm run check:scala-quality`: clean.
- File sizes: `SourceRowsPool.scala` is 251 lines; the largest touched spec is 161. All are under 400.
- Since cycle 3, only `SourceRowsPool.scala`, two test files and documents changed. The `infrastructure.*` and `eval.*` packages I ran in
  cycle 3 (1274 + 5 passed) are unaffected.

### Phase 1: Spec Review — PASS

**Cycle-3 change requests, checked against ruling C:**

1. **CR1, name the fifth mode: done.** It appears in each of these places:
   - design D9 (viii);
   - a new D12 block recording ruling C (D12.1-5 are untouched);
   - D4a, cycle-4 bullet;
   - `specs/source-read-limits/spec.md`: one sentence in the ADDED requirement, plus the scenario "A run whose large roots must run one after
     the other fails busy when the first outlasts the claim budget";
   - the measurements.md section "The fifth busy mode";
   - the CLAUDE.md paragraph ("Five accepted busy modes").

   The wording matches ruling C:
   - request-bound: 10 s, refused 503 + `Retry-After`, on an otherwise idle instance;
   - background: waits for the sibling's own read deadline;
   - small roots: start ahead of a large root that does not fit.

   The PR body is still to be written at Delivery. The orchestrator must carry the fifth mode into it, next to D12.5's four.
2. **CR2, measure the slow first root: done.** Workload (c) was run with the first 25,000-row SQL root slowed to about 16-17 s by
   `DelayingTcpProxy`:

   | Case | Cycle-3 code | Cycle-4 code |
   |---|---|---|
   | Request-bound | Refused at 10.0 s, 3/3, with REST roots refused too (head of line) | Refused at 10.0 s, 3/3, always `sql2`, the second large root |
   | Background | OK in 16.8-17.7 s | OK in 16.7-17.5 s |

   Evidence: `evidence/red-cycle4-ruling-c.txt` and `evidence/after-cycle4-ruling-c.txt`.
3. **CR3, implement ruling C: done.** In `RowsHold`:
   - `ClaimBudget.boundsInUnitWait` is true only for a request deadline. A background (per-claim) unit schedules no in-unit timer at all.
   - `openWhenReady` lets a root that fits start without queueing.
   - `drain` scans the whole queue instead of stopping at its head.
   - The whole-claim start rule is unchanged, so no fragment is possible: a root starts with less than its claim only when it is alone.
   - Red first: both new latch cases were red on e033d43fc.
   - Mutations B1 (head-of-line barrier restored) and B2 (background timeout restored) each turn their case red.

**Judgement 1: does "small roots never fail because of a large one" match ruling C as written?** Yes.
- Ruling C(b) is about admission: "a smaller queued root whose whole claim fits may start ahead of a large root that does not fit, so a large
  root's wait never refuses the small roots of the same run". After the change the small roots start, and are never refused by their own
  wait. Only the large root's wait reaches the budget; the measurement shows it is always `sql2`.
- That the request-bound run then fails as a whole is exactly what ruling C(c) accepts: "a request-bound run ... fails busy". A run is one
  unit with one outcome, and any root failure fails it, as it did before HEL-1987.
- One small wording issue, not blocking: the spec scenario's last clause says "a smaller root of the same run whose whole claim fits is never
  refused because a large root waits". If the large root is refused while a small root is still reading, closing the hold refuses that small
  root's later charges. That is a consequence of the run already failing, not a separate refusal, and the run's outcome is the accepted fifth
  mode either way. "Never waits behind it" would be more precise. See Non-blocking.

**Judgement 2: the background guarantee past 30 s is pinned only by a latch spec.** Acceptable.
- The guarantee is structural, not timing-dependent: for a background budget `openWhenReady` never schedules a timeout, so no code path can
  refuse a queued background root by elapsed time.
- The latch spec proves this with an injected 300 ms per-claim bound and a 1.5 s sibling, and it is red under mutation B2.
- An end-to-end case past 30 s is impossible with a SQL first root, which has a 30 s deadline of its own. It would need a paged REST root
  reading for more than 30 s. That adds only wall-clock time to a mechanism already proven, so it is not required.
- The wait stays finite, as the ruling requires: a waiting root waits only for running siblings, which never wait and end by their own read
  deadlines (30 s for SQL, 120 s for REST paging). The `RowsHold` scaladoc argues there is no deadlock or starvation, and I verified that
  argument against the code: there are finitely many roots, a running root grows only through the non-waiting `tryGrow`, and the large root
  starts at `running == 0` at the latest.

**Constraints:** C1 holds, because the in-unit wait is not a pool acquisition and growth is `tryGrow`. The C2 values are unchanged. C3 is
implemented as described above. Every earlier cycle's change request remains resolved.

### Phase 2: Code Review — PASS
- The change is small and keeps the lock discipline:
  - `drain` collects the tickets that can start under the lock, removes them after the loop, and completes their promises outside the lock;
  - the request-bound timer path is unchanged from cycle 3 (`indexOf` under the lock, then `trySuccess`).
- On close, every waiting root is started with an empty account that refuses its charges, so nothing hangs.
- No dead code, no inline FQNs, and the new method has a named intent (`boundsInUnitWait`).

### Phase 3: UI Review — N/A
No UI-affecting file changed.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- In spec.md, change the new scenario's last clause to "...a smaller root whose whole claim fits never waits behind a large root". The
  current "is never refused" reads as root-level, but a still-reading small root's charges are refused once the run fails and its hold
  closes.
- At Delivery, the PR body must list all five accepted busy modes and the D8 residuals:
  - run walks are bounded per run, not per instance;
  - PDF extraction runs before it is charged;
  - pre-read input is held before the claim;
  - the sample's 25,000-to-1,000 cut happens after its hold closes;
  - HEL-1961's 30 s REST pool waits exceed Pekko's 20 s request timeout.

  The follow-up triage named in D8/D12 also happens at Delivery.
- Still deferred and non-blocking: `SqlConnectorDriver.runGuarded`'s standalone unit is hard-wired to `SourceRowsPool.shared`, so the SQL
  refresh/preview/infer routes have no held-full-pool spec.
