# HEL-1964: One status code and the curated message for a source read-limit refusal

## Description

origin_kind: followup
origin_ticket: HEL-1012

When a source read is refused for a HEL-1012 limit (row cap, body size or value budget), the response is inconsistent:

* `GET /api/data-sources/:id/sample` answers **502**.
* Run and preview paths answer **422**.
* The saved step-preview path shows a generic error instead of the curated limit message.

## Acceptance criteria

* A limit refusal answers the same status code on every route that reads a source. State the choice and why: it is the
  caller's config, not an upstream failure.
* The saved step-preview path shows the curated message, which names the limit and how to raise it.
* A test per route pins the status and the message.

Owner ruling 2026-12-02: standalone, v0.10 (small).

## Owner ruling 2026-12-05 (busy refusals)

Answer `busy-503`: the two retryable busy refusals (the instance large-read / default-read pool busy message
`Server busy with other large REST reads; try again shortly`, and the per-account `Too many REST source reads are
running at once ...` message) answer **503 with `Retry-After`**. Every other (config or data) source read-limit
refusal answers **422** on every route that reads a source.

## Agent notes

Found by the HEL-1012 final-gate skeptic (the sample route swallowed limit errors). Evidence:
`.concertino/runs/HEL-1012/evidence/`. Premise validation for this run:
`.concertino/runs/HEL-1964/evidence/premise-validation.md` (scope grew with HEL-1961 and HEL-1963).
