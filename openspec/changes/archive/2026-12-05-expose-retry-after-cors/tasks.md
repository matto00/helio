## Standing Constraints

- [C1] Every per-path Retry-After test goes through the assembled ApiRoutes(...).routes tree with an allowed Origin; never a route wrapped in its own cors(...); no new production seam is added for tests, and widening any production member's visibility counts as one (a path that cannot be driven escalates).

## 1. Audit

- [x] 1.1 Re-derive the `Retry-After` emitter table and the client response-header table in design.md from the tree (grep backend `Retry-After`, `ServiceError.TooManyRequests(` and `ServiceError.ServiceUnavailable(`; grep frontend `headers.get`, `headers[`, `response.headers`); update design.md if they differ. Verify: both tables match the grep output recorded in files-modified.md.

## 2. Red tests

- [x] 2.1 Add new spec file(s) (design.md D2/D5) with one test per refusal path, 12 in total, each through the assembled `ApiRoutes.routes` with an allowed `Origin` using the seam in D2's table: (1) general `/api` limiter, (2) source-fetch limiter, (3) draft-preview rate limit, (4) draft-preview busy, (5) product-events limiter, (6) insight refresh limiter, (7) pipeline-run guard rate window, (8) pipeline-run guard concurrency cap, (9) source read busy 503, (10) login lockout, (11) CSV upload gate, (12) propose-time source-fetch budget. Each asserts status, `Retry-After`, `Access-Control-Allow-Origin`, `Access-Control-Expose-Headers` containing `Retry-After`, and that its own emitter answered (distinguishing message, or the count discriminator for rows 1, 2 and 5; row 1 on its own `ApiRoutes` instance). Verify: full spec run is red on all 12 per-path tests (and only on the expose-headers assertion) against today's settings; commit the red output as `.txt`.
- [x] 2.2 Add the origins/methods invariants guard (D3). Verify: green before the change, red when the methods list is mutated (revert the mutation).

## 3. Implementation

- [x] 3.1 Add `.withExposedHeaders(Seq("Retry-After"))` to `corsSettings` in `ApiRoutesServiceWiring.scala`. Verify: the new spec file(s) and `ApiRoutesCorsErrorHandlingSpec` pass in full.
- [x] 3.2 Mutation: remove `Retry-After` from the exposed list, run the new spec file(s), every per-path test goes red; revert. Verify: red output saved as evidence.

## 4. Gates

- [x] 4.1 Run the backend gate for the touched area (`nice -n 19 sbt -J-Xmx3g` with `testOnly` of the new specs, `ApiRoutesCorsErrorHandlingSpec`, `RateLimitDirective*`, `DraftPreview*Routes*` specs) and the pre-commit hook. Verify: green, and no file created or grown past ~400 lines.
