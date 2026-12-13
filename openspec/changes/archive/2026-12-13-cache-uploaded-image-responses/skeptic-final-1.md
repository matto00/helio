## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 245a0a5863ec2b1feea546f337d111b6a4717f79 (merge of origin/main cc0759b53 into the branch).
Diff base resolved live with `resolve-review-base.sh` (main/origin): cc0759b531f02583d24e99cdf39cf447517a3791.

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=feature/cache-uploaded-image-responses/HEL-2105`.
- Branch diff (`git diff cc0759b53...HEAD`): production change is confined to `PublicUploadRoutes.scala` (typed `Cache-Control` built from `CacheDirectives.private()`, `max-age(2592000)` and a custom `immutable` directive, attached only to the `Some((upload, bytes))` `complete`). Test change is four new tests in `UploadRoutesSpec.scala`. The rest is the change dir. No frontend, schema or `openspec/specs/**` edits.
- The merge did not touch the reviewed code: `git diff --stat 43da68ac1 HEAD -- backend frontend` shows only `SqlConnectorConfigShapeSpec.scala` (HEL-2102); the remaining delta is HEL-2102's own change dir.
- Premise "uploads are immutable" checked against code, not the narrative: `ImageUploadService.upload` mints `UUID.randomUUID()` and storage key `images/<id>.<ext>` on every upload; `ImageUploadRepository` has only `insert`, `findById` and `existsOwnedBy`. No path rewrites bytes under an existing id, so a long `max-age` with `immutable` is correct.
- The frontend URL builders (`dashboardCanvasImage.ts:32`, `markdownUrls.ts:36`, `ImagePanel.tsx`) append no query string, so the header applies as is.
- Spec deltas: the `image-upload` MODIFIED requirement keeps both existing scenarios and adds the two caching scenarios. The `pwa-installability` MODIFIED requirement matches the baseline title exactly, keeps all three scenarios, and only scopes "never cached" to service-worker caches. Without it the baseline would be literally contradicted, so the delta is needed and correct.
- Gate re-run at the current HEAD (my own run, unpiped, `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.sources.UploadRoutesSpec"` with the lane DB): `Tests: succeeded 16, failed 0`. All four HEL-2105 tests are listed as passing: 200 exact header and count, 404 for an unknown UUID, 404 for `not-a-uuid`, and 500 for a missing stored object.
- The tests can fail. Red evidence: the 200 test failed before the change with `List() had size 0`. The evaluator independently applied mutation (d), a header added outside `handleExceptions`, and the 500 pin went red. Mutation (a), the header around `get`, turned both 404 pins red. The 200 pin compares one exact string and checks there is one header, so changing `private` or dropping `immutable` breaks it, as recorded in mutations (b) and (c).
- Executor piping deviation: the executor's red and green counts came from test-report XML and truncated stdout. My own unpiped run at HEAD reproduces the green result, so no verdict-relevant evidence rests on the piped runs. The red-state claim is backed by the evaluator's independent mutation, and the 200 test cannot pass without the production line.
- Acceptance criteria:
  - AC1 (long-lived browser caching; `public` vs `private` decided): `private, max-age=2592000, immutable`. Design D1 and D3 justify `private` because no shared cache is wanted, the UUID is the capability, and deletion residue stays bounded. An anonymous viewer of a shared dashboard is still cached in their own browser.
  - AC2 (errors not cached): the header exists only on the success `complete`. The 404 and 500 tests and `live-check.txt` confirm this.
  - AC3 (route test pins the header on success and its absence on an error): `UploadRoutesSpec.scala:253-298`.
- Code quality: `PublicUploadRoutes.scala` is 65 lines and `UploadRoutesSpec.scala` is 300, both under the length threshold. The constants are named and the scaladoc states the contract.
- UI judgment: not applicable. There is no `frontend/**` change, and only a response header changed. I did not start any servers.

### Verdict: CONFIRM

### Non-blocking notes
- Live verification of the header through the real server rests on the executor's `live-check.txt` and was not re-run here. The route-level tests use the same route tree, and nothing in `ApiRoutesTree` or `ApiRoutes` adds response headers (grep found no `Cache-Control`, `respondWithHeaders` or `mapResponseHeaders` there).
