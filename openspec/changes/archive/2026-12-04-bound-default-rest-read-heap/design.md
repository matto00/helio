## Context

See proposal.md (Why). Facts this design relies on, each verified in Planning:

- Default-limit REST reads are neither scanned nor permitted: `RestRequestIssuer.issueOutcome` scans only when
  `limit > defaultLimit`; `LargeReadGate.withPermit` runs a read directly when `limit <= systemDefault`.
- Baseline (re-measured on main 4e53a8b37, `LargeReadHeapSpec`, `nice -n 19 sbt -J-Xmx3g`, forked test JVM `-Xmx3g`,
  one repeat): S5a@8MiB tiny objects 217.0 MB, S5b@8MiB one-digit numbers 326.7 MB, S1 82.5, S2 78.8, S3 105.8,
  S7 122.0, S5e-budget 118.6, S4 43.6 (`.concertino/runs/HEL-1961/evidence/.../baseline-heap-main.txt`). Within 0.3 MB
  of HEL-1012's figures on every shape.
- Owner ruling (2026-12-03, `escalation.answered` in `.concertino/runs/HEL-1961/events.jsonl`): raise the backend
  container to 2 GiB; default-limit reads get their OWN pool; opt-in reads (HEL-1012's single permit and its 750,000
  value budget) are untouched; the per-read budget is 25% of the new heap; state the concurrent worst case against the
  new heap; cost accepted; takes effect on the next release only (no deploy from the lane).
- Prod memory: `.github/workflows/cd-backend.yml` is what deploys (its own comment says so), through
  `deploy-cloudrun` with a `flags:` string that today carries no `--memory`. Cloud Run carries a revision's memory to
  later revisions unless changed ("Subsequent revisions will also automatically get this configuration setting unless you
  make explicit updates to change it", docs.cloud.google.com/run/docs/configuring/services/memory-limits), so prod runs
  whatever the last explicit setting was; `infra/deploy-backend.sh` sets `--memory=1Gi`, and every heap budget in the
  repo (RunLimits, DraftPreviewConfig, HEL-1012) assumes 1 GiB / 768 MB heap. The live value cannot be read from the
  lane (C8, no gcloud).
- Cloud Run allows "1 vCPU | Up to 4 GiB" (same page), so `--memory=2Gi` with `--cpu=1` is valid.
- `Dockerfile`: `-XX:MaxRAMPercentage=75.0`, so a 2 GiB container gives a 1,536 MB max heap (2048 x 0.75).

## Goals / Non-Goals

**Goals:** a stated per-read heap bound and a stated per-instance concurrent bound for default-limit REST reads, both
measured; no refusal of any default read that works today at the 2 GiB heap; the 2 GiB memory reaching prod with the
next release through the path that actually deploys.

**Non-Goals:** changing opt-in reads (permit, 750,000 budget, 122 MB in-permit worst case); changing RunLimits (192 MB)
or the draft-preview budget (192 MB, `DRAFT_PREVIEW_MAX_IN_FLIGHT` 2); SQL reads (HEL-1963); the status code of a limit
refusal (HEL-1964); a streaming parser.

## Decisions

### D1. The memory flag goes into BOTH deploy paths, and a guard keeps them equal

`.github/workflows/cd-backend.yml` `flags:` gains `--memory=2Gi`; `infra/deploy-backend.sh` changes `--memory=1Gi` to
`--memory=2Gi`. The code that sizes a 384 MB default-read pool and the flag arrive in the same release, so the pool is
never live on a 1 GiB container through the CD path. `scripts/check-cloud-run-cpu.mjs` (already parses both deploy
paths, CI-wired) gains one rule: both paths carry exactly one `--memory=` token and the values are equal and equal to
`2Gi`; its selftest gains a red case per rule (missing in workflow, mismatch, wrong value). Alternative rejected: only
editing `infra/deploy-backend.sh` (it does not reach Cloud Run per the workflow's own comment).

**Prod heap model.** All readings are absolute MB of used heap measured in a `-Xmx3g` test JVM (the local cap,
HEL-1442; comparable to HEL-1012's runs). They are compared against a modelled prod heap of 1,536 MB (2 GiB x 75%). A
reading is a lower bound on what the same work needs under a smaller heap only in the sense that GC behaviour differs;
the heap budgets below are ceilings on live data, which does not depend on `-Xmx`.

### D2. Scan every default-limit 2xx body and estimate its parse heap

Every 2xx body of a default-limit read goes through the existing `JsonValueScan` (extended to report the count of
object keys as well as values; no String, no AST, one 8 KiB buffer) BEFORE it is decoded. The page's parse-heap
estimate is `E = cV x values + cK x keys + cB x bytes`, with coefficients fitted in task 1 as an UPPER bound: E is at
least 1.10 x the measured in-permit reading for every measured shape (HEL-1012 shapes at 8 MiB and every realistic
shape in D5). Objective: among non-negative coefficients satisfying those constraints, choose the ones minimising E at
the S5b@8MiB extreme (ties: minimise the sum of E over all shapes), so the margin to 384 is not spent for nothing. Paged
shapes (S3, R1) are fitted on the per-page increment (reading at page k minus the post-release reading of the rows kept
before page k), not the cumulative reading, since earlier pages' kept rows are not parse heap. Coefficients live in
`SourceReadLimits`. Opt-in reads keep their existing scan and budget, unchanged.

Because E is linear in (values, keys, bytes), its maximum over every body <= 8 MiB lies at an extreme point: maximum
value density (`[1,1,...]`), maximum key density (`{"a":1}` objects, and one object with many short distinct keys),
and maximum bytes. Task 1.3 reports E at each extreme and measures the key-dense extreme if it differs from S5a (note
`JsObject` deduplicates repeated keys, so repeated-key objects are a corner, one line). If E at any extreme exceeds 384,
the D3 stop rule applies.

The scan's CPU cost on an 8 MiB body is measured in task 1 and recorded; if it exceeds 50 ms on the dev machine, stop
and report before going further (that would be a latency regression for every ordinary large read).

### D3. Per-read budget: 384 MB estimated; refused before decode above it

`DefaultReadBudgetMb = 384` (25% of the 1,536 MB modelled heap). A default-limit page with `E > 384` is refused before
decode with a curated message naming the source, raised as a `SourceReadLimitException` like the opt-in refusal:
`The response is too dense to read safely (about <N> JSON values in <M> MiB); select fewer records or
narrow the response`. `isLimitError` recognises it.

Expected outcome (to be confirmed in task 1, not assumed): every 8 MiB body measured, including S5b at 326.7 MB, fits
under 384 MB, so at today's 8 MiB default no read that works today is refused; the refusal is the backstop for a
denser-than-measured shape or a raised `max-to-strict-bytes`. **Decision rule:** if any measured shape at <= 8 MiB reads
over 384 MB, or the fitted E for it exceeds 384, STOP and report to the orchestrator with the shape and the number; do
not lower anything to make it fit.

### D4. A separate per-instance weighted pool for default reads: 384 MB

A new `DefaultReadHeapPool` (sibling of `LargeReadGate`, same module, same `Future`-based, thread-free waiting and
30 s acquire timeout) holds 384 MB of estimate. Each default-limit page reserves its E after its scan and before its
decode.

- **Grant policy:** a reservation that fits the free capacity is granted at once, even if a larger reservation is
  waiting (no head-of-line blocking, so small reads never queue behind a dense one). A reservation that does not fit
  waits up to 30 s; on timeout the read fails with `LargeReadGate.BusyMessage` (the existing curated busy message; no
  new message). A waiter is granted when releases make it fit; waiters are re-checked in arrival order on each release.
  Because E <= 384 for every admitted page (D3), a lone page always fits an empty pool.
- **Scope:** a read holds at most ONE page reservation at a time. Page k's parse reservation is held from its scan
  until page k's rows have been extracted and the read is about to issue page k+1's request (released BEFORE that
  request is issued), or until the read's holder is closed (below). Rows kept from earlier pages are the read's result,
  not parse heap: see D6.
- **Starvation is accepted:** because a fitting small reservation is granted ahead of a waiting large one, a dense read
  that works alone today (S5b, E about 360 of 384) can be busy-refused after 30 s under sustained contention. This is
  the same busy behaviour opt-in reads already have and is part of the owner's ruling (a separate, bounded pool).

### D4a. Body-bytes pool: the buffered 2xx body is bounded before it is read

The 2xx body of a default-limit read is on the heap (`toStrict`) before its scan, so it cannot be priced by E alone. A
second weighted pool, `DefaultReadBodyPool`, of **256 MB** (thirty-two 8 MiB bodies), is reserved **BEFORE the request
is issued**, weighted by the body limit (8 MiB). Waiting between response headers and `toStrict` is not an option:
pekko-http 1.1.0's `response-entity-subscription-timeout = 1.second` (not overridden in `application.conf` or
`PinnedPoolSettingsCache`) would fail any entity left unsubscribed for over ~1 s as "Request failed" instead of busy
(skeptic round 2, CR1). When the 2xx headers arrive with a `Content-Length`, the reservation shrinks to it (the
difference is released at once, never re-acquired); with no `Content-Length` (chunked) it stays at the limit. A non-2xx
response, a retryable status, a request failure, a timeout or a dropped page releases it. On a 2xx body it is released
as soon as the page's parse reservation is granted (E includes the body term `cB x bytes`, so the body is then priced in
the parse pool), or when the page is refused. A body longer than its declared `Content-Length` is a protocol error in
Pekko's parser, and `toStrict` enforces the limit, so the reservation always covers the body.

Same grant policy and 30 s timeout as D4; a timed-out body wait issues no request and fails with the busy message.
After a body-pool wait a paged read checks `timeLeft()` (as `RestRetry` does after its sleeps) and, past the deadline,
ends the page through the existing `overdue` path instead of issuing a request.

**Consequence, stated:** at most 32 default-limit REST requests are in flight per instance at once, counting each from
before its request is sent until its body is parsed or refused (time to first byte included; requests with a small
`Content-Length` shrink their share as soon as headers arrive). A 33rd waits up to 30 s, then busy-fails. Slow upstream
APIs hold a share while they think. Cloud Run's `--concurrency=80` is per instance; 32 concurrent REST source fetches
on one instance is well above observed use, and the owner accepted a separate bounded pool for default reads.

The body reservation is weighted by the read's EFFECTIVE limit (a source with `maxResponseBytes` below 8 MiB is a
default-limit read and reserves its own smaller limit), not a flat 8 MiB.

**Per-principal cap (no cross-tenant starvation; skeptic round 3, CR1).** Reserving before the request makes time to
first byte a shared resource, so one tenant's slow upstream (no overall header deadline exists; the pinned pool's 30 s
idle timeout resets on every byte, `PinnedPoolSettingsCache.scala:55-60`) could otherwise fill the body pool and make
every other tenant's reads busy-fail. Each default-limit request therefore first takes one of **4** per-principal
slots (a `DraftPreviewGate`-style per-principal count, HEL-1630 precedent), and only then reserves from the body pool.
The principal is the tenant who configured the upstream:

- connector-resolved reads (run, sample, preview, create, infer, dry run): the resolved `Connector`'s `ownerId`, which
  `RestApiConnectorDriver` already has in hand (`resolveConnector` → `credentialFor`) before it builds the request,
  for both `ConnectorResolveContext.Owned` and `.Internal`; no new threading through the engine;
- ephemeral bare-URL infer/test: the calling user. The driver's ephemeral methods take no user today; both callers
  (`SourceService.scala:350`, `PipelineProposalAnalyze.scala:327`) have `user`, so it is passed in as a new parameter.
  Task 1.4 confirms no other caller exists; the shared "anonymous" fallback key is then expected to be unused and
  exists only so a future caller is capped, never uncapped.
- `buildResolvedRequest` returns the resolved connector (or its owner id) alongside the request to `fetchFirstPage`,
  `fetchWithRetry` and the paged fetch, so the connector is not resolved a second time (no extra DB read per request).
- `fetchOverride` test paths have no connector: the per-principal specs run through the real request path with a stub
  connector repository (owner ids chosen per test), never through `fetchOverride`, so they cannot pass vacuously.

A principal at its cap waits on its own queue (holding nothing, taking no pool capacity) up to 30 s, then busy-fails
with its own curated message (below); other principals are unaffected. With 4 slots x 8 MiB, one principal can hold
at most 32 MiB (1/8) of the body pool, so blocking every other tenant would take eight distinct principals with
simultaneously slow upstreams. The slot is released together with the body reservation (or on any failure of the
request).

**Owner ruling 2 (quoted, `ticket.md`): "body-pool-per-principal-4 ... The owner chose this knowingly over
no-body-pool, after being told: a run with more than 4 REST roots slower than 30 s busy-fails, and paged roots squeezed
4 at a time can pass the 120 s paging deadline, both of which work today. Those costs are ACCEPTED".** The cap value 4
is the owner's choice; this design does not re-derive it.

**Same-owner concurrency sources (what shares one owner's 4 slots):** the roots of one run, loaded all at once
(`Future.sequence`, `InProcessExecutionBackend.scala:54`, no limit on the number of roots); join/union/lookup source
secondaries loaded during the walk; up to 3 concurrent real runs per owner (`PIPELINE_RUN_MAX_CONCURRENT`) plus dry
runs; the source sample, preview, create, infer and config-edit re-infer reads; editor grantees' runs and samples of the
owner's pipelines (keyed to the connector owner, not the grantee); and the pipeline-proposal analyze path's ephemeral
reads (keyed to the caller). Every page of a paged read and every retry takes a slot afresh (the slot is released
with the page's body reservation).

**New failure modes, stated (accepted by the ruling):**
1. When one owner already has 4 default-limit requests in flight, a 5th waits up to 30 s and fails with the per-owner
   busy message if none of those 4 finishes within that wait; a run fails as a whole when any root fails (as for any
   root error today).
2. Paged reads: a slot wait counts against the 120 s paging deadline (wall clock from fetch start,
   `RestPagedFetch.scala:43`). Paged roots squeezed 4 at a time can pass it (8 roots at ~70 s in parallel today take
   ~140 s); the read then ends through the existing `overdue` path, whose user-visible text is `budgetError`:
   "Pagination exceeded its 120 s total time budget after N completed pages" (the issuer's internal "Pagination total
   time budget exceeded" is never what a user sees). A slot wait never outlasts the deadline: it is bounded by
   `min(30 s, timeLeft())`, and on expiry past the deadline the page ends through `overdue`.

**Messages (tell the user what happened and what to do):**
- Per-owner cap: `s"Too many REST source reads are running at once for the account that owns this source's connector
  (at most $PerPrincipalSlots at a time); wait for its other runs, previews or schema checks of REST sources to finish,
  then try again"`, the cap interpolated from its constant (`SourceReadLimits.PerPrincipalSlots = 4`), never a literal.
- Instance pools (body or parse) full: the existing `LargeReadGate.BusyMessage` ("Server busy with other large REST
  reads; try again shortly") is reused; it fits (the instance is busy with large reads of other users).

### D4d. Limit messages reach the user through the page prefix (skeptic round 5, CR1)

`RestPagedFetch` prefixes every error from page 2 on with `"Page n: "` (`RestPagedFetch.scala:75`, `:89`), and
`SourceReadLimits.isLimitError`/`forSource` match by exact equality, so today a limit error on page 2+ is treated as
an ordinary failure (`InProcessPipelineEngine.scala:820`) and a root run reports only "Pipeline execution failed"
(`PipelineRunTerminalWrites.scala:105-109`). This is already true of HEL-1012's opt-in "too many JSON values" on page
2+; this change fixes it for every limit message, since it now takes a slot and reservations on every page.

- `isLimitError(err)` and `forSource(name, err)` recognise a limit message with an optional leading `^Page \d+: `
  prefix. The recognised set: the opt-in too-many-values message, the default-read too-dense message (by its fixed
  prefix, since it carries counts), the per-owner busy message (by fixed prefix), `LargeReadGate.BusyMessage`, and the
  paging time-budget `budgetError` (by its fixed prefix "Pagination exceeded its"). `forSource` keeps the page number in
  the final text: `Source "<name>": Page 2: <message>`.
- Making the paging time-budget error a recognised limit error is deliberate: failure mode 2 then reaches a root run as
  `Source "<name>": Pagination exceeded its 120 s total time budget after N completed pages` instead of the generic
  "Pipeline execution failed". It is curated (no body, no credential) already. Any existing test asserting the generic
  message for a paging time-out is updated, and named in the PR.
- Task 1.4 records, for sample, preview, infer, create and the dry run, what each surfaces for each of these messages
  (with and without the page prefix), and each path gets the same recognition if it maps errors itself.

**Lock order (deadlock-free):** a read at any moment holds nothing; or a principal slot only; or a principal slot and a
body reservation; or the parse reservation only. It waits for its principal slot holding nothing, for the body pool
holding only its own principal slot (which no other read can be waiting for, since slots are per principal and
granted independently of the pools), and for the parse pool holding only its slot and body reservation (both released
when the parse reservation is granted).
A parse holder never waits (it releases before the next request). So every wait chain ends at a parse holder that is
running to completion: no cycle. The HEL-1901 page-one probe counts as "the next request": page one's parse reservation
is released before the probe is issued, and the probe takes its own body and then parse reservations.

### D4b. Per-read holder with close semantics (no leak when the outer read ends first)

Each default-limit read gets one `ReadReservations` holder created at its outermost scope (`limited` / `fetchExtract`
/ the run `fetch` / ephemeral), passed down through `RestPagedFetch`, `RestRetrier` and the issuer. Its `close()` is
called when the outermost future completes, whatever the outcome, and:

- is idempotent;
- after close, any new request for a reservation is refused at once and that page issues no request and is not parsed;
- a waiter still pending at close is cancelled (removed from the pool's queue); a grant that races close is released
  immediately;
- close does **NOT** release a reservation that in-flight work still holds (a body still buffering in `toStrict`, a
  synchronous `parseJson` still building its AST, rows still being extracted). That reservation is released by the page
  path itself when that work ends, whatever its outcome (success, failure, exception, `Right(_) if overdue`, the
  deadline's `onDeadline` dropping the page). Releasing it at close would let a second dense parse reserve against
  memory that is still live (skeptic round 2, CR2).
- an idle holder (no in-flight page) holds nothing by construction, since a parse reservation is released before the
  next request and at the end of the page's extraction.
- **the holder owns the per-principal slot too (skeptic round 5, CR2):** a slot waiter pending at close is cancelled
  and leaves the principal's queue; a slot grant that races close is released at once; close never releases a slot held
  by in-flight work (that work releases it itself, on every outcome: success, non-2xx, request failure, body-pool or
  parse-pool busy timeout, too-dense refusal, exception, `overdue`, deadline drop). A leaked slot would otherwise be lost
  for the life of the process (four leaks lock that owner out of default REST reads until restart).
- **per-principal map hygiene:** a principal's entry (count and waiter queue) is removed when its count returns to zero
  and its queue is empty, so the map does not grow with every owner ever seen.

This closes the case where `RestPagedFetch.fetch` completes from the 120 s deadline timer while its loop (or the
HEL-1901 probe) is still running: in-flight work keeps its reservation until it finishes, then releases it; anything
the loop or probe tries afterwards finds the holder closed. Capacity returns to full exactly when the in-flight work
ends, never earlier.

### D4c. Paths and isolation

- **Paths:** every default-limit path that parses a 2xx body (run unpaged and paged, retries included, sample, preview,
  create, infer, ephemeral, and anything else task 1.4's enumeration finds) reserves. `issueTest` never parses a body and
  does not reserve. A path whose caller receives the raw `JsValue` (`fetch`, `fetchEphemeral`) releases when its future
  completes; the caller's later use of that AST is outside the pool. Task 1.4 enumerates those callers; where a caller
  only extracts a bounded result, it is moved onto `fetchExtract`-style scoping; any left outside is named in
  `measurements.md` with its reason.
- **Opt-in reads never touch this pool** and default reads never touch the large-read permit.

### D5. Measured shapes (before and after)

Task 1 extends `LargeReadHeapSpec` (or a sibling `DefaultReadHeapSpec` if the file would pass ~400 lines) and records,
before any production change:

- HEL-1012 shapes at 8 MiB: S5a@8MiB, S5b@8MiB, plus S5d/S5e/S5f/S5g grown to 8 MiB, S3 (8 MiB pages), S1 and S2 at
  8 MiB.
- Realistic 8 MiB (or largest-under-8 MiB) shapes: R1 a paged list response (`{"data":[...],"next":"...","total":N}`
  of ~1 KB records); R2 nested objects (orders with line items and an address object); R3 wide rows (40 short
  fields per record, mixed numbers/strings/booleans/nulls); R4 time-series (`{"prices":[[1700000000000,12345.67],...]}`);
  R5 a large but not dense body near 8 MiB (records with long text fields, ~4 KB each).
- For each: body bytes, values, keys, in-permit (peak) reading, scan time, and the fitted E.

After: the same shapes through the production scan + pool path, showing every one admitted (or the D3 rule tripped),
and a concurrency check (D6).

### D6. Stated per-instance bound and concurrency evidence

**What is bounded per instance (the AC2 statement).** The transient cost of reading default-limit bodies (the buffered
body, its decoded text, its parsed document and the rows taken from it while the page is held) of ALL concurrent
default-limit reads together is at most **body pool 256 MB + parse pool 384 MB = 640 MB** (42% of the 1,536 MB
modelled heap). A body that is waiting for the parse pool is counted in both pools at once for a moment; the 640 MB sum
already covers that overlap, because the body pool alone bounds every body not yet priced in the parse pool.

**Alongside, against the same heap** (each a separate, pre-existing bound, unchanged by this ticket):
opt-in permit 122 MB per instance (HEL-1012, measured) and draft preview 192 MB per instance (two in flight, HEL-1630).
Default reads + opt-in + draft preview = 640 + 122 + 192 = 954 MB (62%).

**Cross-tenant behaviour, named.** Default-limit reads of different tenants now share two pools. One principal can
hold at most 4 body slots (32 MiB, 1/8 of the body pool) however slow its upstream is (D4a); a principal at its cap
waits on its own queue. Starving every other tenant would take eight principals with simultaneously slow upstreams, or
dense bodies filling the parse pool, which is bounded per hold by parse time. A dense read that works alone today can
busy-fail after 30 s under such contention (accepted, D4).

**Not bounded per instance by this ticket, named honestly:**
- The run walk's 192 MB (`RunLimits`) is a budget **per run**, not per instance; concurrent runs are capped per user
  (`PIPELINE_RUN_MAX_CONCURRENT`), not per instance. HEL-1012's "192 + 122 + 192" was a one-of-each figure.
- The rows a read keeps (its result) after a page's parse reservation is released: up to the row cap per read (S3 at
  25,000 Sleeper-shaped rows: 89.8 MB post-release), owned by the consumer (a run's source frame, priced per run by
  `RunLimits`; sample and preview keep at most 1,000 rows). Their instance total scales with the number of concurrent
  reads, as it does today for every source kind (SQL and CSV included). It is not parse heap and is the same for opt-in
  reads after their permit is released. This residual is raised to the owner as a follow-up triage at Delivery (an
  instance-level bound on concurrent runs' frames), not silently absorbed.

Formula as delivered: `heap(default reads) <= 256 + 384 + sum over active reads of kept rows`; the first two terms are
enforced, the third is the residual above.

Tests (red first): pool unit spec (both pools) with an injected capacity proving (a) the sum of granted reservations
never exceeds capacity under concurrent acquires, (b) a small reservation is granted while a large one waits, (c) a
timed-out waiter gets the busy message and leaves no capacity leaked, (d) release happens exactly once on success,
failure and an exception thrown by the read; holder spec (D4b): close is idempotent, a request after close is refused
and issues no request, a pending waiter at close is cancelled, a grant racing close is released, and close does NOT
release a reservation held by in-flight work; driver-level specs with recording pools proving a paged default read holds
at most one page's reservations at a time and releases them before issuing the next request (the HEL-1901 probe
included), the body reservation is taken before the request is issued, shrunk to `Content-Length` when present and kept
at the limit for a chunked response (one case each), and released when the parse reservation is granted; and, with a
blocked stub body or parse so the in-flight work is observably running: the 120 s deadline firing while page k+1 waits
on the parse pool (capacity full once the waiter is cancelled), the deadline firing while a body is mid-read, and the
HEL-1901 probe outliving the fetch — each of the last two asserting BOTH that capacity is still held while the in-flight
work runs AND that both pools are back at full capacity once it ends; a body-pool wait that crosses the paging deadline
ends the page through `overdue` and issues no request; an integration spec against a real local HTTP server (not a
recording pool) where a default-limit read waits on a full body pool for longer than 1 s and ends with
`LargeReadGate.BusyMessage` or succeeds after the pool frees, never "Request failed" — shown red first under a
reservation placed between headers and `toStrict`; a spec proving a
page over the (injected) budget is refused before decode with the curated message naming the source; a spec proving an
opt-in read never reserves from either pool and a default read never takes the permit. `isLimitError` and `forSource`
recognise the parameterised too-dense message by type or fixed prefix, never by equality with a constant. The HEL-1971
permit-order test in `RowCapRunSpec` keeps its title byte-identical and passes unchanged.

### D7. Folded-in test race fix (owner scope addition, 2026-12-03)

`RowCapReadPathsSpec`'s `recordingGate` (lines 20-27) logs `RELEASED` with `f.onComplete`, which nothing awaits; main
CI run 47268595666 failed on "extract its head of rows inside the permit: ACQUIRED, the request, EXTRACT, then RELEASED"
with RELEASED missing. Same race HEL-1971 fixed in `RowCapRunSpec`. Fix test-only, HEL-1971's method: log RELEASED in a
`transform` on the read future so whatever awaits the read sees the entry. Probe first: a forced delay on the RELEASED
logging turns the unmodified test red; the fixed test passes under the same delay. Title byte-identical. Grep every spec
for the same unawaited `onComplete` log pattern on a gate or pool and report it (do not fix beyond this file without
the orchestrator). The PR describes it in its own section.

## Risks / Trade-offs

- [The live prod container may not be 1 GiB today, or the release may not carry the flag] → D1 puts the flag in the
  workflow that deploys and guards it in CI; the PR body states that the 2 GiB takes effect on the next release and that
  the live value was not read from the lane.
- [The estimate under-predicts an unmeasured shape] → upper-bound fit with a 10% margin over every measured shape, and
  task 1.3 reports E at the analytic extremes of an 8 MiB body (D2), so "no read that works today is refused" is a
  bound over every <= 8 MiB body, not a sample.
- [Dense reads wait under load] → only when a pool is in use; small reads are granted at once. A dense read that works
  alone today can be busy-refused after 30 s under contention (D4, accepted).
- [Per-owner cap of 4 (owner ruling 2, accepted)] → the two new failure modes of D4a (5th+ slow concurrent request of one
  owner busy-fails after 30 s; paged roots squeezed 4 at a time can pass the 120 s paging deadline) are stated in the
  PR body, CLAUDE.md's "Per-source read limits" bullet and the spec delta, with a curated per-owner busy message.
- [Body pool reserved before the request, weighted by the 8 MiB limit] → at most 32 default-limit requests in flight per
  instance (D4a, stated consequence); a response with a `Content-Length` (most JSON APIs) shrinks its share to its size
  once headers arrive; chunked responses keep the full 8 MiB share until parsed.
- [Scan CPU on every large ordinary read] → measured in task 1 with a stop rule (D2).
- [The draft-preview and run-walk docs say "25% of a 768 MB heap"] → those budgets are unchanged; their code comments
  and the CLAUDE.md `DRAFT_PREVIEW_MAX_IN_FLIGHT` row are updated to say they were sized against the former 768 MB heap
  and the prod heap is now 1,536 MB. The `pipeline-run-memory-bounds` and `pipeline-draft-preview-api` spec scenarios
  describe how those budgets were measured (under a 768 MB heap) and remain true, so they are not edited.

## Gate-Chain Implications Checklist

Scope: `scripts/check-cloud-run-cpu.mjs` and `scripts/check-cloud-run-cpu.selftest.mjs`, run by `.husky/pre-commit` as `npm run check:cloud-run-cpu` and `npm run check:cloud-run-cpu:selftest` (and by `ci.yml`). Both already ran in the hook before this change; HEL-1961 added the `--memory=2Gi` rules and the memory-parity check to them.

**What does it execute?** `node scripts/check-cloud-run-cpu.mjs` reads `.github/workflows/cd-backend.yml`, `infra/deploy-backend.sh` and `infra/deploy-mcp.sh` as text and compares their `flags:` values and `gcloud run deploy` tokens against the required flags. It runs no subprocess, no network call, no git command and no gcloud. The selftest imports the checker and runs its functions over mutated copies of those three files held in memory; its one filesystem fixture is a temporary directory holding a copy of the MCP deploy script.

**What environment does it inherit, and from where?** Only what the hook gives `npm run` (the user's shell `PATH` and `node`). It reads no environment variable of its own and no `.env` file. It ignores `GIT_DIR` and every other git variable because it never runs git. The repository root is `process.argv[2]` or derived from the script's own file location (`import.meta.url`), not from the current directory, so it does not depend on the hook's cwd.

**Does it write anything outside its own sandbox?** The checker writes nothing (stdout and stderr only). The selftest creates one directory under the OS temp dir (`mkdtempSync(tmpdir()/check-cpu-...)`), writes a copy of `infra/deploy-mcp.sh` into it and removes it in a `finally`-style cleanup (`rmSync`). It writes nothing in the repository or any worktree.

**Does it behave differently from a linked worktree than from a main checkout?** No. Paths resolve from the script's own location, so a linked worktree reads that worktree's three files, exactly as a main checkout reads its own. The scripts use no git state, so a linked worktree's inherited `GIT_DIR` cannot reach them.

**What happens on its first run?** There is no state to initialise: no cache, no lock, no generated file. The first run reads the three files and either prints `check-cloud-run-cpu OK` (exit 0) or lists each problem and exits 1. The selftest's first run creates and removes its temp directory and prints a PASS or FAIL line per case, exiting 1 if any failed. The isolation transcripts for both scripts are in the run's gate-chain evidence.

## Migration Plan

No data migration. Ships with the next release; rollback is reverting the PR (the flag and the pool go together).
