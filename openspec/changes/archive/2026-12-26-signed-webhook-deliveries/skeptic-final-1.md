## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `d713b621495197f263d87938fb4abdb8021f3edb`, base `92dcc42bf` (resolved live). Only `design.md` and `evaluation-2.md` changed after the commit
the evaluator tested. The app ran on 7703/10610 with `webhookSource=owner` and the lane database. Requests were signed by my own Python and
Web Crypto code. Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/skeptic-final/`.

### What I verified (with evidence)

**Acceptance criteria** (`run2.txt`, `run3.txt`, against the running server)

| AC | Result |
| --- | --- |
| 1 GitHub and Stripe connect | GitHub's published vector equals my HMAC. Both set up and stored signed deliveries; GitHub from the page itself |
| 2 raw body, one 401, nothing told before verification | met. Real, Stripe, token, unknown, `%00`, word and upper-case ids gave responses identical to the token path's 401 (date aside). 415, 413 and the malformed-header 401 were identical for four targets. A 3 MiB chunked body is 413 |
| 3 secret encrypted, not shown again | `no-store`, 53 characters, shown once. Absent from the source list, audit metadata, backend log, `localStorage` and `sessionStorage`; ciphertext holds no plaintext. See change request 1 for the request that sets it |
| 4 old Stripe time, replays stated | -295 s and 295 s accepted; -305 s and 306 s refused. Second of two `v1` accepted; `v0` only and repeated `t` refused. Replays are in D8 and the docs |
| 5 ping | 200, no payload row written, earlier row kept |
| 6 source page | seen in a mix of both themes at 1280 and 390 px: no horizontal overflow, consistent with its token sibling |
| 7 token webhooks unchanged, flag off | token plus signature header is 200, bogus `Authorization` plus valid signature is 401. No HEL-604 spec file is in the diff |
| 8 one entry per later service | the ingest path names no service |

**D4a as design and as code.** I read every exit in `deliver`, `afterVerification`, `storeCounted`, `held` and `noted`.

- The table is right. Nothing is held for a note, the source limit is counted once and first, and all releases are idempotent, so a body reader cannot
  reserve after release.
- Neither budget nor slot is chosen by anything but the request and its address, so they reveal nothing about a source.
- One hostile owner: 12 parallel senders with 2 MB bodies, verified, from the same address as owner B. All 20 of B's deliveries were stored, in 0.02 to 0.07 s.
- One owner is stopped by the per-owner cap; it takes four to fill the pool. A stranger's slots are at their own address. Making GitHub send 6,000 requests a
  minute remains possible and is stated. I accept these residuals: every smaller budget can be spent by a stranger for everyone.
- The 4 slots also bound concurrent unverified lookups per network, so the tenfold address budget does not multiply database load.

**Gates I re-ran**

- `testOnly` for webhook, signing, password reset, V173, RLS guard, IP limit and existence-leak specs: 54 suites, 585 passed, 0 failed, 0 aborted (`backend-specs.txt`).
- Jest for the webhook UI and form: 4 suites, 49 passed. `tsc --noEmit`: exit 0. `check-schema-drift`: in sync.
- I did not re-run the full suites, lint or Playwright; the evaluator reports them passing on the same code.

**Console:** the only errors were the pre-login 401 and the requests I made fail, including the 500 below.

### Verdict: REFUTE

One defect, small and contained. The ingest path, D4a, the storage and the UI hold up.

### Change Requests

1. **Setting a signing secret answers `500` for an oversized or slow body, and logs an ERROR with a stack trace.**
   `backend/src/main/scala/com/helio/api/routes/sources/WebhookTokenRoutes.scala:56-57`: `extractStrictEntity(3.seconds, 4096)` fails the route with an exception
   that `TopLevelErrorHandlers` treats as unhandled.
   - Reproduced: 4,096 bytes is `400` with the fixed text; 4,097 and 5,000 bytes (repeated) are `500 {"message":"Internal server error"}`. A GitHub source sent 5,000
     bytes gives `500` too, and so does a body that stalls past 3 s (`run3.txt`). The log says
     `Unhandled exception evaluating POST /api/data-sources/.../signing-secret` ... `IllegalRequestException: Request too large`.
   - A user reaches it from the page: pasting something long into the Stripe field shows "Internal server error" (`st-oversize-500.png`).
   - It contradicts D5 ("a bad body gets fixed text") and the spec: a value that is not at most 255 characters is `400` with a fixed message. Other routes
     answer an oversized body with a 4xx (`DraftPreviewRoutes`, `CspReportRoutes`, `CsvUploadDirectives`).
   - Fix: turn both failures into fixed 4xx answers with no ERROR line. For the oversized Stripe body use the `400` text a wrong secret gets, because that is the
     message the user needs; for the slow one, `408` or `400`. Keep `no-store` and quote nothing. A GitHub source ignores its body, so any fixed 4xx is fine there.
   - Test: red first, over a real server or a streamed entity, for a value over 4,096 bytes and a stalled body, asserting the status, the text and no ERROR log.
     `WebhookSigningSecretSpec` has no case for either.

### Non-blocking notes

- The add-source text for Stripe says to open the source "to get its ... signing secret". For Stripe the user pastes it there; only GitHub's is got there.
- "Events were lost." stays until the secret is replaced, however old. The spec asks for it to outlive later deliveries, but a months-old warning will read as current.
- The in-memory `429` note is keyed by source, so a refusal within a minute of replacing the secret may not be shown (the evaluator found this too).
- Merge order, from the design's own Migration Plan: V173 must land after V171 and V172 or be renumbered. Re-check just before the merge.
