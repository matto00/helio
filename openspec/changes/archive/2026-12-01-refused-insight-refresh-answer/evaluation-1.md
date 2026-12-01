## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `8d7d1fd43975fe002bca84243ce62b119083008a` against base `790fe00d66e92e196b963a2f8d52114c40564de3`
(resolved live with `resolve-review-base.sh`).

### Phase 1: Spec Review — FAIL

The implementation matches the design and the modified requirement. One binding lane constraint is not met.

- ACs: met. The four race cases now answer `Left(NotFound("Output not found"))` when revoked and
  `Left(Forbidden(<viewer message>))` when downgraded. The re-check still runs before any row, charge or send. The role
  shaping of `/insight` and `/insight/history` is untouched. The schema description and the CLAUDE.md text are updated.
  There is no migration and no seam test (the response shape is unchanged).
- Design D2: verified in `InsightRenderService.startRequested`:
  - The claim is taken first, so a concurrent refresh still gets `started: false`.
  - The check runs inside `Future.delegate(...).transform`. On refusal, `abandon` releases `inFlight` and fires the
    observer inside the transform callback, so both happen before the returned future completes.
  - An admitted render is started by `launch` from that same callback. There is no second check and no gap.
  - Automatic triggers go `startRender -> launch -> renderAuthorised`. Before this change they went through
    `renderGuarded(None)` to `renderAuthorised`, so their behaviour is unchanged.
  - The refusal messages match admission exactly: `InsightAccess.scala:20,22` returns "Output not found", and
    `ViewerRefusal` is the same text as the admission 403.
- D3 (the check itself fails): `abandon(Errored)` runs and the future fails. `OutputRoutes.scala:186` goes through
  `ServiceResponse.run` and `onSuccess`, so a failed future becomes the generic error response, not a 202. This is
  tested at the service level only. That is acceptable: the route bridge is existing code and unchanged.
- D4 text: accurate. "the request waits for that re-check, and `started: true` means the render passed it" is true of
  the new code. The `started: false` path skips the check, and the design records that as an accepted trade-off.
- **Lane constraint C12 not honoured** (`.concertino/scratch/HEL-1897/lane-constraints.md`: "Record and COMMIT the red
  run (as .txt)"). The red run and the m1-m4 transcripts exist only in the gitignored
  `.concertino/runs/HEL-1897/evidence/`. The executor's stated reason is that "the hook rejects red commits". That does
  not apply to a `.txt` transcript: no hook runs sbt tests on a text file. The archive has many precedents of red
  transcripts committed under the change dir, for example
  `openspec/changes/archive/2026-09-05-delete-source-conflict-409/evidence/red-before-fix.txt`.
  The red run is genuine. Its content is self-authenticating: the stack trace runs through
  `InsightRenderService.renderGuarded (InsightRenderService.scala:198)`, a method this commit deletes, so the red run
  was taken against pre-fix production code. The defect is only that the transcripts are not committed.

### Phase 2: Code Review — FAIL

Gates I ran myself on the lane DB (`DATABASE_URL=...helio_hel1897 DB_USER=matt`, `nice -n 19`, `sbt -J-Xmx3g`).
Transcripts are in `/home/matt/Development/helio/.concertino/scratch/HEL-1897/eval1/`:

| Shard | Spec files | Result |
| ----- | ---------- | ------ |
| 1 | InsightRefreshGrantRecheckSpec, InsightRenderServiceSpec, OutputInsightReadServiceShapeSpec, InsightRendererSpec, InsightInputAdaptersSpec | 58/58 green |
| 2 | PipelineSchedulerServiceInsightPassSpec, OutputInsightRoleAndRefreshRoutesSpec, OutputInsightRoutesSpec, AskPinRealRouteSpec, InsightSeamSpec | 28/28 green |
| 3 | ExistenceNotLeakedRoutesSpec, AssistantInsightNoRenderSpec (the other test files that reference `InsightRenderService`) | **70 passed, 1 failed** |

Static checks: `npm run check:schemas` clean, `npm run check:scala-quality` clean, and `prettier --check` on CLAUDE.md,
the schema and the change dir clean. No `frontend/**` files changed, so the frontend gates were not triggered.

Issues:

1. **Regression, caused by this diff:**
   `ExistenceNotLeakedRoutesSpec` "pin the per-file count of ServiceError.Forbidden producers so none ships
   unclassified" fails (`ExistenceNotLeakedRoutesSpec.scala:337`): the actual count is `"InsightRenderService.scala" -> 2`,
   the expected count is `-> 1`.
   - The diff adds a second `ServiceError.Forbidden(ViewerRefusal)` producer at
     `InsightRenderService.scala:136-138`, the render-start refusal in `startRequested`.
   - On base the file has 1 producer, and it has 2 after the change (`grep -c`).
   - This guard exists so that every new 403 producer is classified as legitimate or as an existence oracle. The
     executor's green list left this spec out, so it was never run.
2. The new producer is legitimate on the same reasoning as the existing row. A requester who reaches it passed
   admission through `InsightAccess.resolve`, so they already know the Output exists, and the `Viewer` arm means they
   still hold a grant. It still has to be recorded where the guard requires.
3. Non-blocking:
   - The import order in `InsightRenderService.scala:9` puts `WriteAccess` first, out of alphabetical order. This is
     cosmetic, and no rule in CONTRIBUTING.md enforces it.
   - The file grew from 384 to 400 lines, at the ~400-line threshold in CONTRIBUTING.md where a split should be
     proposed in the PR description.

**On the `Thread.sleep(500)` question** (`InsightRefreshGrantRecheckSpec.scala:85`): adequate, and I do not count it as
a defect.
- The assertion is negative: a render that was wrongly launched does not send. A negative assertion about an async
  side effect needs either a synchronisation point or a time window. The correct code has no second event to wait on,
  so no event-based wait can replace the window.
  - Counting observer firings does not remove the window. Under mutation m4 the observer would fire a second time,
    but you would still need a bounded wait to see that the second firing does not happen.
- The sleep fails safe. A slow machine can only make it pass falsely, never fail falsely, so it adds no flakiness.
- Mutation m4 is red with it, which the transcript shows (4 failed), against a fake model that sends with no real
  latency.
- Suggested hardening (non-blocking): after the window, also assert that the render observer fired exactly once for the
  Output. This catches a wrongly launched render that stops before the send, for example on a digest skip or the quota
  gate, which `model.sends shouldBe 0` alone cannot see.

### Phase 3: UI Review — N/A (justified)

The triggers matched only through `schemas/**`, and that change is description-only. No `frontend/**`, `ApiRoutes.scala`
or `openspec/specs/**` file changed. The behaviour change is reachable only in a race between admission and render
start, which the UI cannot drive. The response shapes are unchanged. The route behaviour is covered by the
real-route specs in shard 2, all green. I started no servers.

### Overall: FAIL

### Change Requests

1. Reclassify the new `Forbidden` producer in `InsightRenderService.scala` so the guard passes again. Either one of
   these works:
   - Update `expectedForbiddenProducers` in `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRoutesSpec.scala:559`
     to `"InsightRenderService.scala" -> 2`. Extend its comment (lines 556-558) to cover the HEL-1897 render-start
     refusal: reached only after `InsightAccess.resolve` admitted the caller, and only in the `WriteAccess.Viewer` arm,
     so the caller already holds a grant. Legitimate. Then add a matching row to
     `openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md` next to the
     HEL-1743 row at line 49. The guard's own message says "update expectedForbiddenProducers AND
     forbidden-classification.md together".
   - Or keep a single `ServiceError.Forbidden(...)` construction site, for example a private
     `viewerRefused: ServiceError` value used by both arms, so the count stays at 1. If you do this, still extend the
     comment at line 556 so it names the render-start arm.

   Then re-run `ExistenceNotLeakedRoutesSpec` and the full insight spec set.
2. Honour lane constraint C12. Commit the red run and the m1-m4 mutation transcripts as `.txt` under
   `openspec/changes/refused-insight-refresh-answer/evidence/`, copied from
   `/home/matt/Development/helio/.concertino/runs/HEL-1897/evidence/`. The archive precedent does exactly this.
   Note in the PR that they were committed after the fix. The red run proves its own pre-fix provenance: its stack
   trace runs through `renderGuarded`, which this commit removes.

### Non-blocking Suggestions

- In the four refusal cases, assert that the render observer fired exactly once after the 500 ms window (see the
  `Thread.sleep` note above).
- Sort the imports at `InsightRenderService.scala:9`, and mention the 400-line size in the PR description.
- A route-level race case is optional. `ServiceResponse.run` is unchanged code, so the service-level `Left` and the
  failed-future assertions are enough.
