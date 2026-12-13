## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 43da68ac1b3cabb39a4cc3f2c57e7d913744d2e0. Diff base resolved live: 58a38e251e6cc7fc4f0abde955f99e1d714580a3.
Code changes outside the change directory: `PublicUploadRoutes.scala` and `UploadRoutesSpec.scala` only.

### Phase 1: Spec Review — PASS
- AC1 (a long-lived `Cache-Control` on success, `public` or `private` decided): `private, max-age=2592000, immutable` is set on the `200` only. Design D1/D2 explain the choice: `private`, because the UUID is the capability, a shared dashboard's viewer still caches the image in its own browser, and no shared cache is in front of `/api`. D3 explains the deletion trade-off.
- AC2 (errors not cached): the header is attached only to the `Some((upload, bytes))` `complete` (`PublicUploadRoutes.scala:39-45`). The `None` `404`, the non-UUID `404` and the handler-produced `500` carry none. I confirmed this with my own test run.
- AC3 (a route test pins the header on success and its absence on an error): `UploadRoutesSpec.scala:257-298` has four tests. The success test checks the exact value and that there is exactly one header. The error tests cover two kinds of `404` and a `500`.
- All tasks.md items are checked, and each matches the diff. There is no scope creep.
- Spec deltas: the `image-upload` MODIFIED delta keeps both existing scenarios and adds two. The `pwa-installability` MODIFIED delta keeps all three scenarios and limits the requirement to service-worker caches, which is its stated intent. `frontend/src/pwaConfig.ts` has no rule matching `/api` (lines 74-76), so it is consistent.
- workflow-state `CONSTRAINTS: []`, so there are no standing constraints to check.

### Phase 2: Code Review — PASS
Gates I ran myself, in the worktree, with the lane DB exported, using `nice -n 19 sbt -J-Xmx3g`:
- `testOnly UploadRoutesSpec PublicRouteOwnerIdLeakApiSpec ApiRoutesDashboardImageCanvasSpec`: succeeded 28, failed 0. The two extra specs are the other specs that call `GET /api/uploads/image/:id` through the full `ApiRoutes` tree.
- Mutation check, applied and reverted by me rather than taken from the executor's evidence: mutation (d). I changed the `handleExceptions(topLevelExceptionHandler)` line in `ApiRoutesTree.scala` to `(mapResponseHeaders(_ :+ RawHeader("Cache-Control","evaluator-mutation")) & handleExceptions(...))`, so the header is added outside the exception handler. The full `UploadRoutesSpec` then failed 4 tests and passed 12: the 200 test (`had size 2 instead of expected size 1`), both 404 tests, and the 500 test (`List("evaluator-mutation") was not empty`). This matches `evidence-green-and-mutations.txt` and shows the 500 test can fail. Afterwards I restored the file with `git checkout`, and `git status` was clean.
- `npm run check:scala-quality`: clean. `check:openspec`, `check:spec-structure`, `format:check`, `check:repo-integrity`: pass.
- Frontend gates were not run because no `frontend/**` file changed.

Review against the checklist:
- CONTRIBUTING: imports are grouped with no inline fully-qualified names in shipped code. The magic number is named (`ImageMaxAgeSeconds = 30L * 24 * 60 * 60`). The code uses the typed `Cache-Control` model plus a `CustomCacheDirective` for `immutable`, which Pekko's Scala model lacks; the scaladoc says so. This matches the existing typed usage in `DraftPreviewRoutes.scala:128` and `OAuthRoutes.scala:149`.
- The header is scoped structurally: there is no `respondWithHeader` around the route, so no error path can pick it up.
- The tests are meaningful: the red run failed the 200 test only, and mutations (a) through (d) each fail the expected tests.
- I found no dead code, TODOs, or over-engineering. ETag/304 was left out deliberately, as design Non-Goals explains.

### Phase 3: UI Review — N/A
None of the Phase 3 trigger paths changed: no `frontend/**`, no `ApiRoutes.scala`, no `schemas/**`, and no `openspec/specs/**`. The deltas are only under `openspec/changes/`. No frontend change is needed: `dashboardCanvasImage.ts:32` and `markdownUrls.ts:36` build `/api/uploads/image/<id>` with no query string. The executor's `live-check.txt` matches this header-wise. I started no servers, and nothing is listening on 7537 or 10444.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `UploadRoutesSpec.scala` is now 300 lines, against a soft budget of 250. It was already 253 lines before this change and is well below the ~400-line threshold for a split in this PR, so this is a soft warning only.
- Follow-up candidate from the proposal, which I did not verify: in prod, panel and markdown images use root-relative `/api/uploads/image/<id>` URLs. Whether those reach the Cloud Run backend from Firebase Hosting is a separate question.
