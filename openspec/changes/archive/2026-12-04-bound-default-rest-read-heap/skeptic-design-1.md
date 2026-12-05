## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6 (planning artifacts are untracked; no code change yet).

### What I verified (with evidence)

- Spawn guard: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.
- `openspec validate bound-default-rest-read-heap --type change` reports "valid". The MODIFIED requirement headers match
  `openspec/specs/source-read-limits/spec.md:85` and `:105` exactly.
- Current gating, read from the code:
  - `RestRequestIssuer.scala` (`issueOutcome`) scans only when `limit > defaultLimit`. The scan runs after
    `entity.toStrict(timeout, limit)`, so the whole body is already on the heap when the scan runs.
  - `LargeReadGate.withPermit` runs the read directly when `limit <= systemDefault`.
  - `limited` in `RestApiConnectorDriver.scala:75-76` wraps the outermost scope.
  - The design's statement of these facts is correct.
- (b) Deploy path:
  - `.github/workflows/cd-backend.yml:105` passes a single `flags:` string to `google-github-actions/deploy-cloudrun@v3`. That string already carries `--max-instances=2 --no-cpu-throttling`, which reach Cloud Run today, so `--memory=2Gi` in the same string will reach it too.
  - `infra/deploy-backend.sh:125` has `--memory=1Gi`.
  - `scripts/check-cloud-run-cpu.mjs` already tokenises the non-comment `flags:` value and the backslash-continued `gcloud run deploy` command. It is CI-wired (`ci.yml:63-64`). Adding a token-equality rule plus selftest red cases is a sound guard.
  - `Dockerfile:46` has `-XX:MaxRAMPercentage=75.0`, so 2 GiB gives 1,536 MB. D1 is sound.
- (d) Arithmetic: 192+122+192+384 = 890, which is 57.9% of 1,536. It matches HEL-1012's framing in `archive/2026-12-02-per-source-row-cap/measurements.md:84-87` (192+122+192 = 506 of 768).
  - The terms are not like-for-like. `RunLimits.MaxLiveCells` (`RunLimits.scala`) is a budget per run, not per instance.
  - `PIPELINE_RUN_MAX_CONCURRENT` is per user (`PipelineRunGuardConfig.scala:30`, `PipelineRunRepository.scala:205`).
  - Preview, sample, infer and create reads have no instance cap.
  - So D6 is a "one of each" coincidence, not an instance bound. See CR2.
- (c) Measurement basis:
  - `LargeReadHeapSpec.scala:31-115` samples used-after-GC every 100 ms during decode and parse, plus after row extraction. Body, text, AST and accumulated rows are all live at the sample. "In-permit" is therefore live data, not a transient peak, the same basis HEL-1012 used.
  - Baseline `.concertino/scratch/HEL-1961/baseline-heap-main.txt` reproduces the ticket's figures: S5a@8MiB 217.0, S5b@8MiB 326.7, S3 105.8, S7 122.0.
  - For S5b, the 1.10 upper-bound margin gives at least 359.4 MB against a 384 budget, a 24.6 MB window. The D3 stop rule covers the case where the fit cannot satisfy both. The stop rules (D2 at 50 ms, D3 over 384) are concrete and escalate rather than adjust. That is sound.
- (a) Scope and deadlock: I traced `RestPagedFetch.fetch` (`RestPagedFetch.scala:42-143`), `RestRetrier.issue` and every driver call site (`fetch`, `fetchExtract`, run `fetch`, `fetchWithRetry`, `fetchPaged`, `fetchEphemeral`, `inferSchemaEphemeral`, `inferSchemaForConnector`).
  - Paging is strictly sequential. No page prefetch exists.
  - Release-then-acquire per page, with a single pool, means no hold-and-wait. Deadlock-free as stated.
  - Opt-in reads keep `withPermit` unchanged if the pool is consulted only when `limit <= defaultLimit`.
  - However, the outermost scope can end before the inner loop stops. See CR3.

### Verdict: REFUTE

### Change Requests

1. **Proposal contradicts the owner ruling, design D3 and the spec delta about refusing reads that parse today.**
   - `proposal.md` ("What Changes", bullet 2) says: "Dense bodies of this kind that parse today are refused (sanctioned by the ticket's first acceptance criterion)."
   - The owner ruling (`ticket.md`) says the opposite: "Per-read budget is 25% of the new heap (~384 MB), so no default read that works today is refused." D3 ("at today's 8 MiB default no read that works today is refused") and the spec scenario "The densest measured 8 MiB body still reads" agree with the ruling.
   - Rewrite the proposal bullet so the refusal is the backstop for a denser-than-measured shape or a raised default limit, not something that happens to today's dense bodies.

2. **D6's "instance worst case" is not a bound on concurrent default-limit reads, so AC2 is not yet met.**
   - The pool prices only the parse estimate E of the page currently held. Two per-read costs sit outside it, and nothing limits how many reads carry them at once:
     - (a) The 2xx body buffered by `toStrict` is on the heap before the reservation is requested. That covers the read, the scan and the up-to-30 s pool wait: up to 8 MiB per read, for any number of reads.
     - (b) In a paged default read, rows accumulated from earlier pages are deliberately excluded from the pool. That is up to `rowCap` 25,000 rows, about 90 MB for S3 (post-release 89.8 MB). D4 says they are "priced by RunLimits as the source frame". RunLimits only tallies the frame after the fetch has returned, it is a budget per run, and runs, previews, samples and infers have no per-instance cap.
   - With N concurrent default reads the heap they hold is 384 + N x (8 MiB + accumulated rows), with N unbounded. The 890 MB figure is "one run walk + one opt-in + one draft preview + the pool". That is the same shape HEL-1012 used, but this ticket's AC asks for a stated bound on concurrent default reads.
   - Revise D4/D6 to do one of the following:
     - (i) Add a mechanism that bounds these terms. For example, a per-instance count of active default reads, taken before the first request and held for the whole read. Acquire it strictly before any pool reservation so lock ordering stays deadlock-free. Then put its terms (count x 8 MiB of body, count x worst accumulated rows) in the stated bound.
     - (ii) State the bound honestly as a formula with the unbounded terms named. Then raise that residual to the orchestrator/owner as an escalation instead of presenting 890 MB as the instance worst case.
   - Also label the 192 MB run-walk term as per run in D6 and `measurements.md`.

3. **The scope design leaks pool capacity when `RestPagedFetch`'s outer future completes before its inner work stops.**
   - `RestPagedFetch.fetch` completes `result` from the deadline timer (`onDeadline`, `RestPagedFetch.scala:53-56`) while `loop` may still be running. With HEL-1901, the page-one probe can also still be in flight after the fetch has completed with page one.
   - D4 releases at "the read's outermost scope" (`limited`), which completes with `result.future`. After that, these can all still happen:
     - an in-flight page's body finishes `toStrict` and is scanned, then reserves;
     - a page already waiting up to 30 s for pool capacity is granted;
     - the probe reserves.
   - Nothing would ever release any of those reservations. The pool shrinks permanently, and once it is drained every default read busy-fails. The same applies to the branch `case Right(_) if overdue => budgetError` (`RestPagedFetch.scala:79`), which drops a page that may hold a reservation.
   - Revise D4 to give the per-read reservation holder explicit close semantics:
     - Close is idempotent and releases the current reservation.
     - A reservation requested after close is refused, and the page is not parsed.
     - A waiter still pending at close is cancelled, and a grant that arrives after close is released at once.
     - Every page that a reservation covers is released whatever its outcome.
   - Add red tests to 2.1 for each case:
     - a deadline firing while page k+1 waits on the pool;
     - a deadline firing while a page body is mid-read;
     - the HEL-1901 probe outliving the fetch.
   - Each test must assert that pool capacity returns to full afterwards.

### Non-blocking notes

- D2/D3: the "no false refusals" claim is verified only on measured shapes. Because E is linear in (values, keys, bytes), its maximum over every <= 8 MiB body lies at an extreme point: maximum value density (`1,`), maximum key density (`{"a":1}` or many short keys), or maximum bytes. Have task 1.3 report E at those analytic extremes, and measure the key-dense extreme if it differs from S5a. That would make "no body that parses today is refused" a bound rather than a sample. JsObject deduplicates repeated keys, so a single object with repeated keys is a corner worth one line.
- No head-of-line blocking lets a stream of small reads starve a large waiter (S5b at E of about 360 needs about 94% of the pool) into the 30 s busy refusal. D4/Risks says this only in general terms ("Dense reads wait under load"). Say explicitly that a dense read that works alone today can be busy-refused under contention, as an accepted part of the ruling.
- The ADDED memory requirement has only the "drops the setting" scenario. Consider adding the "paths disagree" scenario that the requirement text and task 2.2 already describe.
- `SourceReadLimits.forSource` adds the source name only for `TooManyValuesMessage`. The new too-dense message is parameterised by counts, so make sure `isLimitError` and `forSource` match on a prefix or type, not by string equality against a constant.
