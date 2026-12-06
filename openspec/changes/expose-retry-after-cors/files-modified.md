- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` — `corsSettings.withExposedHeaders(Seq("Retry-After"))` (the only production change; origins, methods, credentials untouched)
- `backend/src/test/scala/com/helio/testsupport/CorsExposeAssertions.scala` — shared assertion: status, positive Retry-After, ACAO, ACEH contains retry-after, own message
- `backend/src/test/scala/com/helio/testsupport/CorsExposeApiBase.scala` — embedded-PG base building a fresh assembled `ApiRoutes(...).routes` per test from existing constructor params only
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeRateLimitersSpec.scala` — rows 1, 2, 5, 6 plus the origins/methods invariants guard (D3)
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeServiceRefusalsSpec.scala` — rows 10 (login lockout), 11 (CSV gate), 12 (propose-time budget)
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeDraftPreviewSpec.scala` — rows 3, 4 (bound server for the held request, as DraftPreviewAbortSpec)
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeRunGuardSpec.scala` — rows 7, 8 (real guard + run repositories)
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeSourceBusySpec.scala` — row 9 (real driver with held LargeReadGate permit, assembled tree)
- `openspec/changes/expose-retry-after-cors/red-run.txt`, `green-and-mutation-run.txt` — evidence

Notes
- Audit (task 1.1): re-grepped `Retry-After`/`ServiceError.TooManyRequests(`/`ServiceError.ServiceUnavailable(` in backend main and `headers.get`/`headers[`/`response.headers` in frontend src. Emitters: RateLimitDirective, ServiceResponse (TooManyRequests/ServiceUnavailable), DraftPreviewRoutes busy, CsvUploadDirectives; ServiceError producers: SourceFetchBudget, LoginThrottle, PipelineRunExecutor (2), SourceReadRefusal; DraftSaveService only maps to a body field. Client header readers: runToUpdate.ts:53 (retry-after), draftPreviewClient.ts:111 (Retry-After), Content-Type in pipelineRunFanout.ts:281 and usePipelineRunEvents.ts:216 (safelisted). Both design.md tables match; no design change.
- Stale comment left alone (HEL-1989 owns services/auth/*): `backend/src/main/scala/com/helio/services/auth/LoginThrottle.scala:92` says "a cross-origin browser cannot read Retry-After"; after this change it can.
