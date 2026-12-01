# HEL-1897: Refused insight refresh still answers 202 started=true with no attempt recorded

## Description

origin_kind: followup
origin_ticket: HEL-1882

`POST /api/outputs/:id/insight/refresh` (manual or pin) re-checks edit access when the render starts, since HEL-1882.
If the caller lost edit access between the route check and the render start, the render is refused silently:

* the response is still `202 {started: true}`;
* no attempt row is written, so `GET /insight` `lastAttempt` never shows that anything happened.

This can only happen in a race, but the caller is told a render started when none did.

Decide in Planning which fix to make, and escalate if the choice needs a product call:

* (a) record the refused attempt with a status the read shapes already handle;
* (b) answer `started: false`, or the route's existing 403/404, when the refusal can be known before the response;
* (c) both.

Keep the existing role shaping of `/insight` and `/insight/history`.

## Agent notes

* The HEL-1882 render-start re-check runs before any attempt row, quota charge or model call. Keep that ordering: a
  refused render must never charge quota or call the model.
* Prove it red-first with the same race harness HEL-1882 used. Its evidence is in `.concertino/runs/HEL-1882/evidence/`
  in the main checkout.

## Acceptance criteria (from the driver brief)

* Red-first with the HEL-1882 race harness (`InsightRefreshGrantRecheckSpec`), mutation-proven; full spec files run.
* The render-start re-check stays before any attempt row, quota charge or model call.
* Role shaping of `/insight` and `/insight/history` unchanged (a viewer sees no status detail).
* Contract text changes go in the same change: `schemas/` description and the CLAUDE.md endpoint text.
* A seam test only if the response shape changes for the client (it does not under the chosen option, see design.md).
* No migration (latest on main is V150; V151 would be next, none needed).
