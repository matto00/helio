# HEL-1990: Expose Retry-After through CORS so cross-origin clients can read it

## Description

In prod the frontend (Firebase Hosting) and the backend (Cloud Run) are on different origins. `ApiRoutesServiceWiring.corsSettings` sets allowed origins and methods but no exposed headers. `Retry-After` is not a CORS-safelisted response header, so browser JavaScript cannot read it in prod.

Today that affects:

* `frontend/src/features/pipelines/services/runToUpdate.ts`, which reads `retry-after` on a pipeline-run guard 429 so Home can word the wait (HEL-1578). In prod it never sees the header.
* HEL-499's login lockout `429`, which sends `Retry-After`. The client currently relies on the wait being in the body message instead.

## Scope

* Add `Retry-After` to the CORS exposed headers (`withExposedHeaders`).
* Check whether anything else the client reads from a response header has the same problem, and list what you find.

## Acceptance criteria

* A backend test sends a cross-origin request with an allowed `Origin` to a route that answers `429` with `Retry-After`, and asserts that `Access-Control-Expose-Headers` includes `Retry-After`. Shown red against the current CORS settings.
* No change to allowed origins or methods.

## Driver additions (binding for this run)

* Every path that answers 429/503 with `Retry-After` is covered by its own test (general and per-route rate limiters, pipeline-run guard, draft-preview busy, HEL-1964 busy 503, HEL-499 login lockout, CSV upload gate), red first, failable by mutation.
* Allowed origins, methods and credentials stay exactly as they are; only exposed headers change. Nothing that widens what a cross-origin caller can SEND is in scope.
* Do not edit `services/auth/*`, `infrastructure/persistence/auth/LoginAttemptRepository.scala` or their specs (HEL-1989 owns them).
* Any file this PR creates or grows past ~400 lines is split in this PR.

origin_kind: followup
origin_ticket: HEL-499
