# HEL-597: REST rate-limit handling (429 backoff, configurable throttle)

## Description

`RestApiConnector` treats any non-2xx as a terminal `Left("HTTP <status>: <body>")`, including 429 Too Many
Requests. With pagination fan-out (HEL-427 pagination ticket, since shipped as HEL-1013) a multi-page pull will hammer
a rate-limited API and fail. This ticket adds 429/`Retry-After` backoff and an optional client-side throttle so
paginated REST pulls are well-behaved.

Premise note (orchestrator, 2026-12-02, see `.concertino/runs/HEL-597/evidence/premise-validation.md`): the class is
now `RestApiConnectorDriver`; since HEL-1903 requests are issued by `RestRequestIssuer` and composed by
`RestRequestComposer`; HEL-1013 added `RestPagedFetch` (120 s total budget, `maxRequests`), and today any failure on any
page, a 429 included, is never retried and fails the whole fetch as `Page N: ...`. HEL-1877 bounds the error-body read.

## Scope

* On HTTP 429 (and optionally 503), honor a `Retry-After` header (seconds or HTTP-date) with bounded exponential
  backoff + jitter and a max-retry cap; applies per request, including each pagination page.
* Optional configurable throttle on `RestApiConfig` (max requests/second or min inter-request delay) to proactively
  pace fan-out.
* Exhausted retries produce a curated `fetchError` (HEL-468), not a raw body dump; log the cause per HEL-311 hygiene.
* Keep the connector's connection-pool/timeout settings intact.

## Acceptance criteria

* A 429 with `Retry-After` is retried after the indicated delay and succeeds if the API recovers within the cap.
* Backoff is bounded (max retries + max total wait) and jittered; exhaustion yields a curated error.
* The optional throttle paces requests to the configured rate (verified in a test with a mocked clock).
* Non-429 errors keep their existing terminal behavior.
* ScalaTest for backoff + throttle using mocked HTTP responses.
* Backward-compatible: sources without a throttle/retry config behave as today for non-429 responses.

## Driver additions (2026-12-02, recorded in design.md)

* Resolve in Planning: (a) interaction with HEL-1013's 120 s total budget and `maxRequests` (does a retry count as a
  request; does waiting count against 120 s; a `Retry-After` longer than what remains fails fast, never sleeps past the
  budget); (b) whether interactive single-request paths (preview/infer/test/create) retry at all; (c) a huge or hostile
  `Retry-After` is clamped; (d) the egress guard runs before every retry; (e) no `Thread.sleep` in actor/request paths.
* New config fields in `schemas/sources/data-source.schema.json` and the create-pipeline request schema, validated
  with `400` on bad values (an unknown key inside is `400`), and in helio-mcp's REST source types/docs (no MCP deploy).
* Red first, plus mutations. No migration expected (config is JSON).

## Out of scope

* Pagination itself, OAuth2, response shaping (own tickets).
