## Standing Constraints

- none

## 1. Red tests first

- [x] 1.1 In `backend/src/test/scala/com/helio/api/routes/sources/UploadRoutesSpec.scala`, add a test: a `200` for a fresh upload carries exactly one `Cache-Control` header whose value is `private, max-age=2592000, immutable` (compare the rendered header value string, and assert the header count is 1).
- [x] 1.2 Add a test: `404` for an unknown well-formed id carries no `Cache-Control` header.
- [x] 1.3 Add a test: a non-UUID id (`not-a-uuid`, distinct from 1.2's well-formed unknown UUID) answers the route's own `404` (the `None` branch: `ImageUploadIdSegment` is `Segment.map`, so it matches any non-empty segment) with no `Cache-Control` header.
- [x] 1.4 Add a test: a `5xx` when the stored object cannot be read (for example remove the uploaded object from the test's local uploads root, or use a failing filesystem seam if one exists) carries no `Cache-Control` header. If no failure seam can be reached without production-code changes, record why and keep 1.2 and 1.3 as the error-path pins.
- [x] 1.5 Run the full `UploadRoutesSpec` file (`nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.sources.UploadRoutesSpec"`): 1.1 fails, 1.2-1.4 pass (they pin the absence that already holds). Save the output as `.txt` evidence and commit it before any production change.

## 2. Implementation

- [x] 2.1 In `backend/src/main/scala/com/helio/api/routes/sources/PublicUploadRoutes.scala`, attach `Cache-Control: private, max-age=2592000, immutable` to the success `complete` only (design D4), using Pekko's typed `Cache-Control` header model with the directives as named constants, not a raw string header. Update the scaladoc to state the caching contract.
- [x] 2.2 Re-run the full `UploadRoutesSpec` file: all green. Save as evidence.
- [x] 2.3 Mutation checks, each reverted after, each red output recorded: (a) move the header to wrap the whole route (`respondWithHeader` around `get`), so 1.2 and 1.3 fail; (b) change `private` to `public`, so 1.1 fails; (c) drop `immutable` or change max-age, so 1.1 fails; (d) wrap the whole `ApiRoutesTree.routes` value, outside `handleExceptions(topLevelExceptionHandler)`, in `mapResponseHeaders` adding `Cache-Control`, so 1.4 fails (design D4; a mount-level wrapper is inert against the `500` and is not the mutation).
- [x] 2.4 Confirm `frontend/src/pwaConfig.ts` `pwaRuntimeCaching` still matches no `/api` URL (no change; the `pwa-installability` delta scopes its requirement to service-worker caches, design D5).

## 3. Verification

- [x] 3.1 Live check against the lane backend (lane DB `helio_hel2105`, servers via `start-servers.sh` with `DATABASE_URL` exported in the same command): upload an image, `curl -sS -D -` the GET and a GET for an unknown id; record both header blocks. Stop the servers with `stop-servers.sh` afterwards.
- [x] 3.2 Confirm no frontend change is needed: the three URL builders (`frontend/src/theme/dashboardCanvasImage.ts`, `frontend/src/features/panels/ui/markdownUrls.ts`, `frontend/src/features/panels/ui/ImagePanel.tsx`) append no query string.
- [x] 3.3 Scala formatting and code-quality checks pass through the pre-commit hook.
