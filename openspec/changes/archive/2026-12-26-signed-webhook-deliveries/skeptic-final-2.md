## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `55ea9ad52bc9bae0f3775c5d94e364e2524ddabc`, base `92dcc42bf` (resolved live). The app ran on 7703/10610 with
`webhookSource=owner` and the lane database. Requests were signed by my own Python and Node code. Evidence is under
`/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/skeptic-final2/`.

### What I verified (with evidence)

**Round 1's change request is resolved** (`run.txt`, running server). Bodies of 4,097 bytes, 5,000 bytes and 1 MB:

- Stripe source: `400` with Stripe's text. GitHub source: a fixed `400`, no secret made. Token source: its own `400`.
- An unknown id and another user's source: `404`, so ownership is still decided first.
- A stalled body is `408` after 3.1 s; a cut-off one is `400`. All size cases are `no-store` and none repeats the value.
- No ERROR line and no secret in the backend log. Pasting 5,000 characters into the page shows Stripe's text (`oversize-light-1280.png`).

**Acceptance criteria**

| AC | Result |
| --- | --- |
| 1 GitHub and Stripe connect | both set up through the page and stored deliveries I signed, in both themes (`ui.txt`) |
| 2 raw body, one 401 | wrong signature for a GitHub, Stripe, token and unknown source, `%00`, a word and an upper-case id: identical to the token path's 401 (date aside). The `413`, `415`, `408` and `503` cases rest on the uniformity spec, which I ran, and on round 1. See note 1 for ids over the server's URL limit |
| 3 secret never shown again | shown once; not in page, `localStorage` or `sessionStorage` after reload, audit rows or log; audit metadata is `{}` |
| 4 old Stripe time, replays stated | -297 s accepted; -303 s and +303 s refused. Replays are in D8, the connectors README |
| 5 ping | `200`, `rowCount: 0`, the earlier stored delivery kept |
| 6 source page | looked at 1280 and 390 px in both themes: no horizontal overflow; same section rhythm, buttons and notices as the token section |
| 7 token webhooks, flag | `200` with and without an added signature header, `413` and `415` as before. No tier default changed |
| 8 one entry per later service | the ingest path names no service |

**D4a, as design and code.** I read `deliver`, `afterVerification`, `storeCounted`, `held`, `noted`, the pool and the buffer again.

- The source limit is counted once and first; the hold is released before every note; releases are idempotent; a reader cannot reserve after release.
- 12 parallel senders of one owner with verified 1.9 MB bodies got 61 stored, 140 `429` and 93 `503`. All 25 deliveries of a second owner from the same
  address were stored, the slowest in 0.033 s.
- The stated residuals (GitHub made to send 6,000 a minute; four owners at their cap) are honest, and a smaller budget would be easier to abuse.
- A replaced secret starts with no limit note, and a refusal straight after the replacement is shown. That was round 1's third note.

**Deletes.** Deleting the owner's signed sources left 0 of their encrypted credentials.

**Gates I re-ran.** `testOnly` for webhook, signing, password reset, V173, RLS guard, IP limits and existence leak: 55 suites, 597 passed, 0 failed,
0 aborted (`backend.txt`). I did not re-run the full suites, Jest, lint or Playwright; the evaluator reports them passing on this commit.

**Console:** the only errors were the two `400` responses I provoked.

### Verdict: CONFIRM

### Non-blocking notes

1. **One spec sentence is not true of the real server.** The "Malformed path id" scenario says a 4,000-character id gets the `401`. Pekko refuses any URL over 2,048
   characters first, with `414` (seen at 2,030 characters and up; 2,000 gives the `401`). The spec test passes only because it bypasses the server. It is
   harmless: it happens for every route and token kind alike and tells nothing about a source. Round 1's run shows it too, but that report did not mention it.
   Say in the spec that a URL over the server's length limit gets the server's own `414`, or use a 1,500-character id in the spec and test.
2. `helio-api-contract/SKILL.md` still says a bad secret body "is one fixed `400`"; add the `408` for a stalled one (evaluation 3 says so too).
3. **Merge order.** `origin/main` stops at V170. This change is V173, so by its own Migration Plan it must merge after V171 and V172 or be renumbered with them.
   The auditor has to check this immediately before the merge.
4. Lane database rows I made are listed in `users.txt`; they go when the lane database is dropped.
