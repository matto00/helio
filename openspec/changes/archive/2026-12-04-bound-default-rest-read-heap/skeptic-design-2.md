## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6. The planning artifacts are untracked, and there is no code change yet.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.
- **OpenSpec validation:** `openspec validate bound-default-rest-read-heap --type change` reports "valid".

**Round-1 change requests:**

- **CR1 (proposal contradicted the ruling): resolved.** proposal.md bullet 2 now says no default read that works today is refused. It calls the refusal "the backstop for a denser-than-measured shape or a raised default body limit". This matches the ticket ruling, D3 and the spec scenario "The densest measured 8 MiB body still reads".
- **CR2 (no per-instance bound): resolved in substance, but the mechanism chosen is broken (new CR1 below).**
  - D4a adds a 128 MB body pool.
  - D6 now separates what is bounded per instance (128 + 384 = 512 MB) from what is not.
  - The 192 MB run-walk term is labelled "per run".
  - The kept-rows residual is named as a formula term and raised to the owner as a follow-up.
  - I checked the raw-`JsValue` callers. `RestApiConnectorDriver.fetch(config, resolveContext)` and `fetchEphemeral` have no production caller outside the driver (grep of `backend/src/main/scala`; the only external REST read is `SourceService.scala:466` through `fetchExtract`). So D4's "callers outside the pool" residual is small in practice. Task 1.4 records it either way.
- **CR3 (outer future ends before the inner work): partly resolved.**
  - D4b adds the holder, tasks 2.1 and 3.3 add the tests, and the spec adds the "abandoned read" scenario.
  - D4b's release-at-close rule reintroduces the over-commit the pools exist to prevent (new CR2 below).

**Round-1 non-blocking notes:** all four are taken up.

- D2 adds the analytic extremes, including repeated-key objects.
- D4 accepts starvation explicitly.
- The ADDED memory requirement gains the "paths disagree" scenario.
- D6 and task 3.4 require `isLimitError`/`forSource` to match by type or prefix.

**New parts, checked against the code:**

- **D4a body pool: reserve after the 2xx status, before `toStrict`.**
  - `RestRequestIssuer.scala:76-93` waits on `Http().singleRequest`, then branches on the status, then calls `response.entity.toStrict(timeout, limit)`. D4a puts a wait of up to 30 s between the response arriving and the entity being consumed.
  - The project pins `pekko-http` 1.1.0 (`backend/build.sbt:271`). Its `reference.conf` (pekko-http-core_2.13-1.1.0.jar, lines 627-631) says: "The pool implementation will fail a connection early and clear the slot if a response entity was not subscribed during the given time period after the response was dispatched ... `response-entity-subscription-timeout = 1.second`".
  - `singleRequest` runs on the host connection pool. The pinned settings (`PinnedPoolSettingsCache.scala:55-60`) override only connecting and idle timeouts. `backend/src/main/resources/application.conf` has no `pekko.http` overrides.
  - Result: any body-pool wait longer than about 1 s fails the entity. The later `toStrict` fails and the issuer's `.recover` turns it into `Left("Request failed")`, not the busy message D4a promises. The waiting response also holds a host-pool connection slot throughout.
  - The planned driver specs use recording pools that grant at once, so nothing in task 2.1 would catch this. See CR1.
- **D4b close semantics:** see CR2.
  - `RestPagedFetch.scala:52-56` completes `result` from the timer while `loop` or the HEL-1901 probe (`:261-273`) can still be inside `issue`.
  - Inside `issue`, the body is decoded and `parseJson`'d synchronously in the `toStrict` `.map` (`RestRequestIssuer.scala:93-107`). That work cannot be cancelled once started.
- **D4a/D4b lock order:** the deadlock-free argument holds.
  - A read waits for the body pool holding nothing, and for the parse pool holding only a body reservation.
  - A parse holder never waits: it releases before the next request, the HEL-1901 probe included, if that probe is treated as a request.
  - A retryable non-2xx response (`RestRetry.scala:127-129`) is discarded unread and never reserves.
  - I found no cycle.
- **D6 arithmetic:** 128 + 384 = 512, and 512 + 122 + 192 = 826 of 1,536 (53.8%). The opt-in 122 MB and the draft-preview 192 MB (2 in flight x a 96 MB bound) are per-instance bounds that already exist, so the sum is like-for-like this time.
- **D7, the folded-in race:**
  - `RowCapReadPathsSpec.scala:20-27`: `recordingGate` logs RELEASED with an unawaited `f.onComplete`, as D7 says.
  - HEL-1971's method is in `backend/src/test/scala/com/helio/services/pipelines/RowCapRunSpec.scala:31-35` (`f.transform { done => log.add("RELEASED") ...`).
  - A grep for `onComplete(_ => log` across `backend/src/test/scala` hits only `RowCapReadPathsSpec.scala`.
  - The probe-red-first, byte-identical-title and report-only scope are concrete. D7 is sound.
- **Baseline:** the ticket figures (S5a@8MiB 217.0, S5b@8MiB 326.7) are consistent with round 1's read of `.concertino/scratch/HEL-1961/baseline-heap-main.txt`. No re-measurement was needed for this gate.

### Verdict: REFUTE

### Change Requests

1. **D4a's body-pool wait sits between the response headers and `toStrict`, so with the repo's Pekko 1.1.0 settings any wait over about 1 s fails the read as "Request failed". The busy path D4a promises never happens, and every red test planned would miss this.**
   - Evidence: `response-entity-subscription-timeout = 1.second` (pekko-http-core 1.1.0 `reference.conf`, comment quoted above), with no override in `application.conf` or `PinnedPoolSettingsCache`.
   - Revise D4a, the matching proposal bullet and the spec requirement "Concurrent default-limit reads are bounded per instance" so that no pool wait happens while an unconsumed response entity is held. Either option below is acceptable, but the design must pick one and state its consequence:
     - (a) Reserve the body before the request is issued, weighted by the body limit. Optionally shrink it to the declared `Content-Length` once headers arrive, by releasing the difference. State the consequence: at most 16 default-limit requests in flight per instance, including time to first byte, so slow APIs queue and then busy-fail. The lock order stays valid, because the read still holds nothing when it waits.
     - (b) Raise `response-entity-subscription-timeout` for the pinned REST pool above the 30 s pool wait. State the cost: a connection slot held per waiter, and the effect on every other user of `PinnedPoolSettingsCache`, including `ContentSourceSupport.fetchUrl`.
   - Add to task 2.1 a red test against a real local HTTP server, not a recording pool. A default-limit read made to wait on a full body pool for longer than 1 s must end with `LargeReadGate.BusyMessage`, or succeed after the pool frees, and never with "Request failed". It must be shown red under the current D4a ordering.

2. **D4b's `close()` releases reservations still held by in-flight work, which breaks the D6 bound. The spec requirement text also contradicts its own scenario.**
   - D4b says close "releases whatever reservation (body or parse) the holder holds". Close runs when the outermost future completes, and that can be the 120 s deadline timer (`RestPagedFetch.scala:52-56`) or the HEL-1901 page-one result while the probe is still in flight. At that moment the loop's current page may be in two states:
     - mid-`toStrict`: up to 8 MiB still buffering for up to 30 s;
     - mid-`parseJson`: synchronous, uncancellable, building an AST priced at E of up to about 360 MB.
   - Releasing at close returns that capacity while the heap is still live. A second read can then reserve it, so two dense parses run at once against a 384 MB pool. That is exactly the over-commit D6 says cannot happen.
   - The spec has the same contradiction. The requirement text says a reservation is released "when the read is abandoned". The scenario "An abandoned read returns its capacity" says, correctly, "once its in-flight work ends both pools are back at their full capacity".
   - Revise D4b, the spec requirement text and task 2.1 so that close:
     - refuses new reservation requests;
     - cancels pending waiters;
     - releases a grant that arrives after close;
     - does NOT release a reservation an in-flight body read or parse still holds. That one is released by the page path when the work ends, whatever the outcome.
   - Change the D6/2.1 tests "deadline firing while a body is mid-read" and "HEL-1901 probe outliving the fetch". Each must assert both points:
     - capacity is not returned while the in-flight read or parse is still running, for example with a blocked stub body;
     - capacity is fully returned once that work ends.
   - As written, those tests would pass under the leaky semantics.

### Non-blocking notes

- **D4 / the HEL-1901 probe:** say explicitly that the probe counts as "the next request" for the release-before-request rule. Page one's parse reservation is then released before the probe is issued, and the probe takes its own body and parse reservations. The lock-order argument depends on this.
- **D4a when the body arrives after its declared length:** "a body longer than a declared `Content-Length` is a protocol error" is right for Pekko's parser. Have task 2.1 include one case with `Content-Length` absent (chunked), weighted at the limit, so the weighting rule is exercised both ways.
- **Body-pool wait vs the paging deadline:** under option (a) in CR1, a body-pool wait that crosses the paging deadline should end the page through `overdue` rather than issue a request after the deadline. Task 3.4 should check `timeLeft()` after the wait, as RestRetry does after its sleeps (`RestRetry.scala:114-127`).
