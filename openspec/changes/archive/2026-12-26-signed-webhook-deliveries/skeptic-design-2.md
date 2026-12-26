## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` plus the uncommitted change directory.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh ... skeptic-design` printed `READY count=1`; read in full.
- **Artifacts:** `openspec validate signed-webhook-deliveries --strict` says valid. No placeholders. Every AC has a task: 1 (2.3, 4.1, 4.5, 4.7),
  2 (4.2, 4.3), 3 (4.4), 4 (4.1, 2.9), 5 (4.5), 6 (3.x, 4.7), 7 (C5, C6), 8 (D1).
- **GitHub vector** reproduced with `openssl dgst -sha256 -hmac`: `757107ea...8b043e17`. stripe-python line 128 keys the HMAC with
  the whole secret string, as D's table says.
- **D4 against the code.** `WebhookIngestRoutes.read` is today's `_ ++ _` fold. `WeightedReadPool.tryGrow` exists, never queues, and
  answers `false` past capacity, so "reserve, then allocate, then release the old array" can be built as written (peak 1 + 2 = 3 MiB).
  `application.conf` has `max-chunk-size = 2049k` with a comment that says the same as D4's "Outside the pool".
- **Address key.** `ClientIpResolver.keyOf` gives an IPv4 key with no wide part, and a /64 with a wide /48. D4's choice is well defined.
- **Path id.** Source ids are minted with `UUID.randomUUID().toString` at every create site, so "lower-case UUID" excludes no real source.
- **Master key.** `EnvMasterKeyProvider.wrapDataKey` answers `NoKeyConfigured` without touching a row, so D3 step 2's `503` is
  decided from the server alone.
- **Locks and the write (D5, D7).** `replaceWebhookDelivery` checks the token by an UPDATE under `lockSource`; swapping that one statement
  keeps the property. The reset holds `users` FOR UPDATE and creation takes it FOR SHARE, so a reset and a secret creation serialize.
- **Migrations.** `origin/main` still ends at V170; no `outOfOrder` in backend code. HEL-606's design uses V172 and other tables, and
  touches the same delivery write, as this design says.

### Stated selection criterion

"two services behind one small interface; no new way to learn that a source exists; an unverified body can never
take memory from other users' reads." (design.md, Goals). For the scheme choice (D1): "A generic setting could not express Stripe's
timestamp or repeated signatures, and would let a user configure a weak check."

### Prior change requests

- skeptic-design-1.md #1: "**The unverified pool counts payload bytes, not the heap they hold (D4, spec "Unverified bodies are bounded on their own").**"
  - "Copy arriving bytes into flat storage (for example, a buffer grown in the same steps as the reservation) so heap held is proportional
    to bytes reserved, whatever the chunk sizes. Charge the copy made when a buffer grows and any final `compact`." — RESOLVED (D4: chunks
    copied into one flat array, the new array reserved with `tryGrow` before it is made, old one released after, no final copy; spec: "The
    memory a body holds SHALL be what those limits count, in whatever pieces it is sent")
  - "Add to 4.3 and 4.6 a body sent as 1-byte chunks, with the full pool's heap measured against a stated bound, and a mutation back to
    `_ ++ _` shown red." — RESOLVED (tasks 4.3 and 4.6: "against 32 MiB", mutation "go back to `_ ++ _`"; spec scenario "A body in one-byte chunks")
  - "Correct "a stalled sender holds 64 KiB". [...] State what is outside the pool, and test the stalled sender both ways or limit the
    claim to bytes the route has received." — RESOLVED (D4 "Outside the pool, as today"; the claim is now about bytes the route
    received: "a sender stalled after a few bytes holds 64 KiB" and the scenario "declares a 2 MiB body, sends a few bytes and stops")
- skeptic-design-1.md #2: "Specify that an id which is not in the form Helio mints (a UUID) is never queried as given and takes the no-row path
  at the same cost, and add `%00`, an overlong id and a non-UUID id to 4.2." — RESOLVED (D3 step 4, a fixed nil UUID is queried; spec
  scenario "Malformed path id"; task 4.2 lists all three)
- skeptic-design-1.md #3, four parts:
  - "Decide what happens for `429` and `503` and make both texts say it." — RESOLVED (D7 and the requirement "The owner sees the last
    verified delivery's result" agree: `429` kept apart in `last_limited_at` and shown on its own, capacity `503` recorded, a database
    `503` exempt; scenario "Events lost to the limit"; task 4.5)
  - "Add it as MODIFIED, limited to token deliveries, or the merged spec contradicts itself." — RESOLVED ("Deliveries are bounded before
    they are expensive" is in the delta: "For a delivery judged by its token, and only after the token is accepted")
  - "Say that a signed delivery gets its own fixed text for 5 seconds." — RESOLVED (spec: "`408`, whose text says 5 seconds")
  - "Limit it to token sources." — RESOLVED ("The detail of a source that takes a token SHALL show")

The round 1 notes were taken up too: the /48 key, the shared-sender risk, no master key, session-only `DELETE`, pings under the per-source
limit, and the token reader fixed in this change.

### Criterion drift

Unchanged. Both quoted criteria are word for word those recorded in round 1.

### Verdict: CONFIRM

### Non-blocking notes

1. **The flat array can outlive its reservation after the read.** `PageHold.toParse` releases the body reservation and keeps only
   `estimate`, which is priced on the body's length. Today `body.compact` makes the held bytes exact. On the token path D4 fills an array
   "of the size it has already reserved", which is 2 MiB when no length is declared, so a 10-byte chunked body would keep 2 MiB through
   the parse and the write while only a tiny estimate is counted. Copy to an exact array when the body is much shorter than
   its array (inside the reservation still held), or grow the token array too. The signed path has a smaller form of this (at most
   double, or 64 KiB). Add a case for a short undeclared body to 2.6's unit spec.
2. **Replacing a secret.** The link's `credential_id` is ON DELETE CASCADE, so the link must point at the new credential before the old one
   is deleted, or the link row goes with it. Say whether a replacement clears `last_result` and `last_limited_at`; keeping them is more useful.
3. **Result writes.** Key the `refused`, `setup_check` and `last_limited_at` statements on `credential_id` as well as the source, so a delivery
   verified with a replaced secret does not set the new one's status. A ping whose secret was replaced in between should answer `401`, as a delivery does.
4. **New audit actions** need labels in `AuditEventLabels`, next to `data_source.ingest_token.*`.
5. **Field name.** D5 names `lastResult` but not the field for the limit time; settle it in the schema (2.2/2.8) before the frontend types.
