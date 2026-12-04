## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6. The planning artifacts are untracked, and there is no code change yet.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/bound-default-rest-read-heap/HEL-1961`.
- **OpenSpec:** `openspec validate bound-default-rest-read-heap --type change` reports "Change 'bound-default-rest-read-heap' is valid". The two MODIFIED requirement headers match `openspec/specs/source-read-limits/spec.md:85` and `:105` exactly.

**Round-2 change requests:**

- **CR1 (body-pool wait between the headers and `toStrict`): resolved.**
  - D4a now reserves the body before the request is issued, at 256 MB, which is 32 bodies of 8 MiB. It cites the 1 s `response-entity-subscription-timeout`. I re-read that in `pekko-http-core_2.13-1.1.0.jar` `reference.conf:631`.
  - D4a states the consequence: 32 requests in flight, time to first byte included, a 33rd waits and then busy-fails.
  - The spec adds "No pool wait SHALL occur while a received response body is held unread". After `toStrict` the body is read, so the parse-pool wait is consistent with this.
  - D6 and task 2.1 add the real local HTTP server spec, shown red first under the old ordering.
  - D4a and task 3.4 add the `timeLeft()` check after a body-pool wait. This matches `RestRetry.scala:114-127`.
- **CR2 (close released in-flight reservations): resolved.**
  - D4b: close refuses new requests, cancels waiters, releases a grant that races close, and does NOT release a reservation that in-flight work holds.
  - The spec requirement text now says the reservation "SHALL stay held until that work ends", which agrees with the "abandoned read" scenario.
  - The D6/2.1 deadline and probe tests now assert both points: capacity is held while the blocked work runs, and is full once it ends.
- **Round-2 non-blocking notes: all three taken up.** The probe counts as "the next request" (D4a lock order). There is one chunked case and one `Content-Length` case (D6). The deadline is checked after a body wait.

**The rest of the design, checked against the code:**

- **Call sites:**
  - Every default-limit parse funnels through `RestRequestIssuer.issueOutcome`: `issuePage` and `issueAndParse` at `:48-63`, and `RestRetrier` through `RestApiConnectorDriver.scala:71`.
  - `issueTest` (`:125-140`) streams through `RestResponseReads.countWithinLimit`, which keeps a byte count and buffers nothing. D4c is right to exempt it.
  - The unpaged run path extracts and `take(maxRows)` inside `limited` (`RestApiConnectorDriver.scala:286-295`). `fetchExtract` does the same (`:166-170`).
  - The only external raw-`JsValue` caller is still `SourceService.scala:466`, through `fetchExtract`.
  - The response is not decompressed anywhere: a grep for Coders, Gzip and Accept-Encoding in `backend/src/main/scala` finds nothing. So "a body longer than its `Content-Length` is a protocol error" holds, and shrinking the reservation to `Content-Length` is safe.
- **HEL-1901 probe (`RestPagedFetch.scala:106-135`):**
  - The probe's `.map` closure captures page one's `rows`, but not `page`.
  - Once the probe is issued, page one's AST is reachable only through its rows. Those rows are the read's result, the D6 "kept rows" residual.
  - So releasing page one's parse reservation before the probe is consistent with D6.
- **Paged loop (`RestPagedFetch.scala:71-99`):** `RestPagination.next` reads `page.json` after `toRows`. The parse reservation must therefore cover that call, and D4 releases it "about to issue page k+1's request", which covers it. The deadline path (`:53-56`) completes `result` while `loop` runs. D4b now handles that correctly.
- **Lock order:**
  - A read waits for the body pool holding nothing, and waits for the parse pool holding only its body reservation.
  - A parse holder runs `parseJson` and extraction synchronously and never waits.
  - The retry sleeps in `RestRetry.scala:111-117` happen before `issueOnce`, so the design holds nothing during them.
  - I found no cycle.
- **Arithmetic:** 32 x 8 MiB = 256 MB. 256 + 384 = 640 MB, which is 41.7% of 1,536 MB. 640 + 122 + 192 = 954 MB, which is 62.1%. 2048 x 0.75 = 1,536 MB.
- **Deploy facts:**
  - `.github/workflows/cd-backend.yml:105` `flags:` carries no `--memory`.
  - `infra/deploy-backend.sh:125` has `--memory=1Gi`.
  - `Dockerfile:46` has `MaxRAMPercentage=75.0`.
  - `scripts/check-cloud-run-cpu.mjs` and its selftest exist and are CI-wired (`ci.yml:63-64`).
- **D7:** `RowCapReadPathsSpec.scala:25` is the only `onComplete(_ => log.add("RELEASED"))` in `backend/src/test/scala`. The `TraceContextDirectiveSpec` hits are a different pattern, about trace context.
- **Baseline:** `.concertino/scratch/HEL-1961/baseline-heap-main.txt` agrees with the ticket and design figures (S5a@8MiB 217.0, S5b@8MiB 326.7, S3 105.8 in-permit / 89.8 post-release).
- **Body-pool hold time, the new finding (CR1 below):**
  - `PinnedPoolSettingsCache.scala:55-60` sets connecting 10 s, client idle 30 s, and no total request timeout.
  - The `response-entity-subscription-timeout` does not start until a response is dispatched.
  - So a reservation taken before `singleRequest` is held until the headers arrive. That time is bounded only by the 30 s idle timeout per byte of silence, not by any total. Then up to 30 s more for `toStrict`.

### Verdict: REFUTE

### Change Requests

1. **D4a turns time to first byte into a per-instance resource shared by every tenant, and nothing limits how much of it one principal can hold. The design states the 32-in-flight consequence only for benign load.**
   - Today a slow or hostile upstream costs only the user who configured it.
   - Under D4a, every default-limit REST read on the instance reserves 8 MiB of a 256 MB pool before its request. It keeps that reservation until the headers arrive and the body is buffered or the request fails. The pinned pool bounds only silence (idle 30 s per gap). A server that answers slowly, or drips header bytes, holds the reservation for as long as it keeps the connection alive.
   - One principal can therefore occupy the whole body pool. The 30/min source-fetch limit plus sample, preview, infer and up to 3 concurrent runs with several REST roots each is enough. Their own slow endpoint is all it takes, and it need not even be malicious: a report API that takes 25 s will do. Every other tenant's default REST reads on that instance then busy-fail after 30 s. That is a cross-tenant availability regression against today, where no default read shares anything.
   - The owner ruling accepted busy-fail from dense reads competing for a bounded pool. It did not accept starvation driven by upstream latency, and D4a's justification ("32 concurrent REST source fetches on one instance is well above observed use") does not address it.
   - The repo already solved this exact shape. HEL-1630's `DraftPreviewGate` (`DraftPreviewGate.scala:16`, `DraftPreviewConfig.DefaultMaxInFlightPerPrincipal = 2`) takes a per-principal slot "so a slow upload cannot hold one" (CLAUDE.md `DRAFT_PREVIEW_MAX_IN_FLIGHT`).
   - Revise D4a, the spec requirement "Concurrent default-limit reads are bounded per instance", and tasks 2.1 and 3.3/3.4 to do ONE of the following:
     - (a) **Per-principal cap.** Add a per-principal cap on concurrent body-pool reservations, with a stated value and the principal named per path. Use the pipeline owner for run paths, which reach the driver as `ConnectorResolveContext.Internal` with no user today, so state how the key is threaded. Use the caller for owned, ephemeral and infer paths. A principal over its cap busy-fails, or waits, without taking pool capacity. Add a red test showing that one principal at its cap cannot block another principal's read.
     - (b) **Keep time to first byte out of the shared pool, and state the cost.** One way is the round-2 option (b): raise `response-entity-subscription-timeout` on the pinned REST pool above the pool wait and reserve after the headers. A principal can then hold capacity only for a bounded `toStrict` (at most 30 s) plus a parse. State that per-reservation bound and the remaining cross-tenant exposure.
     - (c) **Escalate.** If neither is taken, the orchestrator raises the cross-tenant consequence to the owner as an escalation before execution, with the numbers above. It is a product trade-off the existing ruling did not cover.
   - Whichever is chosen, D6 and the Risks section must name the cross-tenant behaviour explicitly.

### Non-blocking notes

- **Spec scenario title.** `specs/source-read-limits/spec.md`, the MODIFIED "An opt-in body is bounded by its JSON value count", keeps the title "Default-limit reads are not scanned". The ADDED requirement now says they ARE scanned. The scenario body is correct, so only the title contradicts it. Rename it, for example to "Default-limit reads are not held to the opt-in value budget".
- **E fit objective (D2, task 1.3).**
  - "E >= 1.10 x reading for every shape" admits any sufficiently large coefficients. State the objective, for example the smallest coefficients that satisfy the constraints, or minimising E at the S5b extreme.
  - S3's in-permit reading (105.8 MB) includes earlier pages' kept rows (89.8 MB post-release). A per-page E fitted to it overstates per-page parse heap and can push S5b's E toward 384 for no reason. Fit paged shapes on the per-page increment.
- **Body weighting.** A source with `maxResponseBytes` below the 8 MiB default is a default-limit read (`limit <= defaultLimit`). Weight its body reservation by its effective limit, not a flat 8 MiB.
- **Busy message wording.** `LargeReadGate.BusyMessage` says "Server busy with other large REST reads". Reusing it for an ordinary default read is accurate enough, but consider whether the PR should note the wording.
