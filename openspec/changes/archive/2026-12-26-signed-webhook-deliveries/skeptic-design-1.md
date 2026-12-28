## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295` plus the uncommitted change directory.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh ... skeptic-design` printed `READY count=0`.
- **Service facts.** GitHub's published vector reproduced with `openssl dgst -sha256 -hmac` (`757107ea...8b043e17`). Stripe's page
  text (lane copy `docs/stripe-webhooks.md`, lines 568, 647, 753-772, 798-808) supports `v1` only, `v0` ignored, one signature per
  active secret for up to 7 days, a 5 minute default tolerance and retries for up to 3 days. The whole `whsec_` string is the key:
  `stripe-python-webhook.py.txt` line 128.
- **Order of checks and uniform 401 (D2, D3).** Compared with `WebhookIngestRoutes` and `WebhookIngestService.admit/deliver`. The token
  path stays first and unchanged. Refusals before the lookup depend on the request alone, except for item 2 below.
- **Secret store (D5).** `connector_credentials` (V92) is owner-only under FORCE RLS. `rewrapAllBelow` covers every row, so rotation
  covers the new ones. `ConnectorCredentialRepository.list` has no caller in `backend/src/main`. The delete sites named (source delete,
  teardown, reset) match the code, and user deletion cascades.
- **Replace race (D7).** `replaceWebhookDelivery` re-checks the token hash under `lockSource`; swapping in `credential_id` keeps the property.
- **HEL-606.** Read its design. The overlap (config payload, delivery write, status, page text) is named, and the merge order for
  V171/V172/V173 is stated.
- **Memory of a buffered body.** Measured, see item 1.
- **Path id as a query key.** Probed, see item 2.

### Stated selection criterion

"two services behind one small interface; no new way to learn that a source exists; an unverified body can never take memory from other
users' reads." (design.md, Goals). For the scheme choice (D1): "A generic setting could not express Stripe's timestamp or repeated
signatures, and would let a user configure a weak check."

### Verdict: REFUTE

The overall shape is sound. Item 1 breaks the design's main safety claim and lets a stranger exhaust the heap; items 2 and 3 are small.

### Change Requests

1. **The unverified pool counts payload bytes, not the heap they hold (D4, spec "Unverified bodies are bounded on their own").**
   The body is accumulated today by `runFold(ByteString.empty)(_ ++ _)` (`WebhookIngestRoutes.read`), and D4 changes only how much is
   reserved. Pekko's parser emits one compacted ByteString per HTTP chunk (`HttpMessageParser.scala:288`), so a sender picks how many
   objects a body becomes. I measured the retained heap of a 2 MiB body built that way (Pekko 1.1.3, JDK 21):

   | Chunk size | Heap held |
   | --- | --- |
   | 8192 B | 0.8 MiB (GC noise; about 2 expected) |
   | 64 B | 3.4 MiB |
   | 8 B | 13.2 MiB |
   | 1 B | 105.4 MiB |

   A 1-byte chunk costs 6 bytes on the wire, so that body is about 12.6 MB sent in 5 s. The pool admits 16 such bodies (4 addresses x 4).
   That is about 1.7 GiB against a production heap of 1,536 MB (`Dockerfile:53`): an unauthenticated out-of-memory of the whole
   instance, not a `503` on signed deliveries. The token path has the same accumulation, but only a token holder can reach it.
   I did not check whether Cloud Run's front end merges chunks; the design must not depend on it.

   Required:
   - Copy arriving bytes into flat storage (for example, a buffer grown in the same steps as the reservation) so heap held is
     proportional to bytes reserved, whatever the chunk sizes. Charge the copy made when a buffer grows and any final `compact`.
   - Add to 4.3 and 4.6 a body sent as 1-byte chunks, with the full pool's heap measured against a stated bound, and a mutation back
     to `_ ++ _` shown red.
   - Correct "a stalled sender holds 64 KiB". One declared chunk of up to 2049k is buffered inside Pekko's parser before the route sees a
     byte (the comment on `max-chunk-size` in `application.conf` says so). That exposure is not new, but D4 and the "stalled sender"
     scenario claim the opposite. State what is outside the pool, and test the stalled sender both ways or limit the claim to
     bytes the route has received.

2. **A malformed path id gives a stranger a `503` and an ERROR log line (D3 step 4).** The path id becomes a query parameter for the first
   time. Pekko decodes `/api/ingest/webhook/%00` to a segment holding U+0000, and Postgres refuses it as a bound text parameter
   (`22021 invalid byte sequence for encoding "UTF8": 0x00`, probed on the lane database). By D3 step 5 that is a "failed lookup": `503`
   plus an ERROR. The spec says a source that does not exist gets the `401`. Specify that an id which is not in the form Helio mints (a UUID)
   is never queried as given and takes the no-row path at the same cost, and add `%00`, an overlong id and a non-UUID id to 4.2.

3. **The artifacts contradict each other on what the owner sees and on existing requirements.**
   - D7 says "a `429` is not recorded", while the spec says the status "SHALL give the time and result of the last verified delivery: stored,
     setup ping, or refused with the fixed reason the sender got". A `429` is a verified, refused delivery, and it is the one that silently
     loses GitHub events, since GitHub does not retry. As designed the page would show "stored" while events are dropped. The
     post-verification `503`s are not covered by either text. Decide what happens for `429` and `503` and make both texts say it. If a
     `429` stays unrecorded, the spec must exempt it and the page must say so.
   - The existing requirement "Deliveries are bounded before they are expensive" is not in the delta, yet says `415`, `413`, `503`
     and `408` come "Only after the token is accepted" with a read of "10 seconds". Signed deliveries do the opposite, in 5 seconds.
     Add it as MODIFIED, limited to token deliveries, or the merged spec contradicts itself.
   - `WebhookRefusal.ReadTimeout` says "within 10 seconds". Say that a signed delivery gets its own fixed text for 5 seconds.
   - "The source page shows how to send data" requires the token wording and controls on every webhook source. Limit it to token sources.

### Non-blocking notes

- **Address key.** The limiter resolves an IPv6 client to its /64 plus a wider /48 budget (`ClientIpResolver`). Say which key the 4-body
  cap uses. With the /64 alone, one /48 holder can fill the pool, so "about 4 addresses" is one network.
- **Shared senders.** All GitHub users' events come from the same few GitHub addresses, so the 4-body cap, like the 600 per minute, is
  shared by all of them, and anyone with a repository can make GitHub send to any Helio URL. Name the cap in the Risks entry that
  already covers the 600.
- **No usable master key.** D3's dummy payload has to be encrypted by something; say what happens when no key is configured. If every
  decrypt fails because of the key, a uniform `503` tells a stranger nothing about a source and avoids the page's "a `401` means the
  secret does not match" being wrong.
- **`DELETE .../signing-secret` with an access token.** The token's revoke answers `403`; the spec states "session only" for `POST` only.
- **Verified pings** skip the per-source limit but write the status row. Harmless in size; charging the limit would close it.
- **Follow-up candidate (Medium-or-above, or fix here since the reader is shared):** the token path's `_ ++ _` accumulation has the same
  50-fold gap between the reserved and held bytes for a token holder.
