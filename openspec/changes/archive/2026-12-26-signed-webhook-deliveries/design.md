## Context

See `proposal.md` for why, `specs/` for behaviour. Checked on `92dcc42bf`: `WebhookIngestService.admit` finds a source by
token hash before the body is read; `deliver` then applies type, rate, length and capacity checks. Encrypted secrets are
`connector_credentials` rows (V92), re-wrapped on key rotation by `RewrapConnectorCredentialsJob`.

Service facts, read 2026-12-26:

| | GitHub | Stripe |
| --- | --- | --- |
| Header | `X-Hub-Signature-256: sha256=<hex>` | `Stripe-Signature: t=..,v1=..[,v1=..]` plus unknown entries to accept and ignore |
| Signed bytes | the body | `t` + `.` + the body; only `v1` counts (`v0` is a sandbox decoy) |
| Key | the secret's UTF-8 bytes | the whole `whsec_...` string's bytes (stripe-python `_webhook.py`; the docs only say "the secret") |
| Freshness | none signed | `t`; 5 minutes is their libraries' default; each retry is signed anew |
| Secret change | one secret | the old one signs too, for up to 7 days |
| Failure | 10 s, no automatic retry; the user can redeliver | retried for up to 3 days |

Pages: docs.github.com/en/webhooks (`validating-webhook-deliveries`, `best-practices-for-using-webhooks`,
`webhook-events-and-payloads`, `creating-webhooks`, `handling-failed-webhook-deliveries`); docs.stripe.com/webhooks,
docs.stripe.com/api/events/object. GitHub publishes a test vector (secret `It's a Secret to Everybody`, body
`Hello, World!`, `757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17`). Stripe publishes none, so its vector
is the docs' Event object, signed in the spec by independent code (`openssl`, output committed).

## Goals / Non-Goals

**Goals:** two services behind one small interface; no new way to learn that a source exists; an unverified body can never
take memory from other users' reads. **Non-Goals:** see the proposal.

## Decisions

**D1. A scheme per service, not a "header + algorithm" setting.** `WebhookSignatureScheme`: `id`, `header`,
`present(headers, now): Option[Presented]` (parses and checks freshness, from the request alone), `matches(presented,
secret, body)`, `secret: Created | Pasted(rule)`, `isSetupCheck(headers)`. `WebhookSignatureSchemes.all` holds GitHub and
Stripe. A generic setting could not express Stripe's timestamp or repeated signatures, and would let a user configure a weak
check. A later service adds one object, one frontend entry and its id in the schema.

**D2. The request picks the path.** (a) Any `Authorization` header: today's token path, untouched, whatever else is sent.
(b) Otherwise, exactly one known signature header: the signed path. (c) Neither, or more than one signature header or line:
today's path with no token, so today's `401`. A token source needs no new check, and a signed source has no token to find.

**D3. Signed path, in order.**

1. A per-address limit of its own, 6,000 per 60 s (D4a), before anything.
2. From the request and the server only: no usable master key (`503`: no signature can be checked for anyone), content type
   and encoding (`415`), declared length over 2 MiB (`413`), a header that does not parse or a stale Stripe time (`401`).
   None of these depends on the source, so none says anything about it.
3. The body, under the unverified limits of D4 (`503`, `408`, `413`, `400`).
4. One privileged lookup by path id, `webhook_signing_secrets` joined to `data_sources` and `connector_credentials`. An id
   that is not in the form Helio mints (lower-case UUID) is never bound: a fixed nil UUID is queried instead, at the same cost (Pekko
   decodes `%00`, which Postgres refuses as an error). No row, another service or an undecryptable secret all give a random
   per-process key, after the same decrypt work on a dummy payload. Then one HMAC and `MessageDigest.isEqual` over raw
   digests, for every `v1`.
5. No match: the shared `401`. A failed lookup is the existing `503`, whatever the source. ONE undecryptable secret (the
   master key works, this row does not) logs an ERROR with the source id and is still a `401`: a `503` would say it exists.
6. Verified: the owner's flag (`FeatureGate.decide`, as today), the per-source limit, then the setup check (D6) or the rest of
   `deliver` as today. A stranger can therefore not spend a source's limit.

HEL-604 never used the caller's id as a bypass-pool query key. A signature does not name its source, so here it must be one;
only a verified caller sees any effect, and ids are random UUIDs.

**D4. What a stranger can make the server do**, per request: read at most 2 MiB for at most 5 s, one indexed lookup, one
decrypt, one HMAC (about 5 ms at 2 MiB). Memory is a separate `UnverifiedBodyPool`: 32 MiB per instance, at most 4 bodies per
client address, waiting at most 1 s, then `503`. The sender picks the chunk sizes, and appending chunks (`_ ++ _`, today's reader)
keeps one object per chunk: 2 MiB in 1-byte chunks held 105 MiB when measured. So arriving bytes are COPIED into one flat array,
and the chunk is dropped. The array starts at 64 KiB and doubles, up to 2 MiB; the new array is reserved with
`WeightedReadPool.tryGrow` before it is made and the old one released after the copy. Each array is charged the heap it takes: G1 gives
a 2 MiB array 3 MiB (measured), so a 2 MiB body peaks at 5 MiB and the pool holds 10 of them. The result wraps the array, or an
exact copy when the array is much larger. Heap held is then what the pool counts, whatever the chunks are.

Outside the pool, as today: bytes Pekko holds before the route sees them, at most one chunk of 2,049 KiB per connection
(`max-chunk-size`). That exists on every route already; this change neither adds to it nor claims to bound it.

The shared default-read pools are touched only after verification; `deliver`'s body callback hands over the bytes and releases
the unverified hold then, so they are always reserved somewhere (D4a says what a verified delivery holds until then). The address key is `ClientIpResolver`'s WIDE one (IPv4 address,
IPv6 /48), so one network cannot take many shares; a request with none shares one entry. Residual: from about 4 networks that
really send 2 MiB bodies without pause, signed deliveries get `503`s. Token deliveries and all other reads are unaffected.

The token path's reader has the same per-chunk cost, reachable by a token holder. It is the same function, so it is fixed here:
it fills a flat array of the size it has already reserved. Its limits and answers do not change.

**D4a. Limits per address when the address is shared (AMENDMENT 2026-12-26, after the design gate; from a security review and the
coordinator).** For a token an address is roughly one sender. For a signature it is GitHub or Stripe, sending for all Helio users from a
few addresses, so whatever one user or stranger can use up per address is taken from everyone. GitHub does not send a refused
delivery again; Stripe retries for up to 3 days. Published address ranges prove nothing (anyone can make GitHub send) and are not used.

- **Slot.** The network slot limits bodies whose sender is UNKNOWN. It is given back as soon as the signature and flag are checked; only the
  byte reservation stays until the shared one takes over. (As first built it was kept through the owner's capacity wait of up to 3 s,
  so one owner at their quota could stop every other owner's deliveries.)
- **Bytes.** Verified deliveries that wait hold at most 8 MiB of the 32 for one owner; past that the owner's delivery is a busy `503`
  at once, recorded as refused. Small events hold 64 KiB, so 128 of them can wait.
- **Requests.** 600 a minute would be reached by 20 sources at their own limit of 30, or by 1,200 users with one event every two
  minutes, if all came from one address. Signed requests get their own budget, 6,000 a minute
  (`WEBHOOK_SIGNED_INGEST_IP_LIMIT`): 200 sources at their limit, or 12,000 such users, per address. Its first refusal in a window is
  logged, as for every policy. At 100 a second the server spends about 1 ms of HMAC each at the largest body, and less than that for a lookup.
- **No budget for failures.** It would have to be smaller than the total to add anything, and a stranger can spend it for everyone:
  a repository of theirs with a wrong secret makes GitHub itself send the failures. A failure costs the server what a success
  does up to that point, so one ceiling covers both.
- **Per source** (30 a minute) is counted only after verification, so nobody else can spend it. It is counted once, and FIRST: before the
  owner's byte cap, the setup check and the shared wait. Whatever follows it therefore happens at most 30 times a minute per source.
- **Nothing is held for a note.** On every exit after verification that does not store (limit, byte cap, setup check, busy, content), the
  whole hold is released before any database statement, and the note does not keep the body reachable. Otherwise a slow database lets the
  owner the cap is meant to stop fill the pool with bodies that already have their answer.
- **Statements.** The `429` note is decided in memory, so past the first one in a minute no statement is sent at all (a conditional UPDATE
  would still be a round trip each). Every other note is behind the per-source limit: at most 30 single-row UPDATEs a minute per
  source, no more than the writes accepted deliveries make, so they need no limit of their own.

  | Exit of a signed delivery | Limits already counted | Held when it waits on the database |
  | --- | --- | --- |
  | address budget; `503`, `415`, `413`, stale or bad header | address | nothing, no statement |
  | body refused, `401`, failed lookup | address, slot | slot and bytes during the one lookup and the flag read |
  | `429` | + source | nothing; one note a minute |
  | setup check, byte cap | + source | nothing |
  | busy, `400`, `422` | + source, owner bytes, shared pools | nothing |
  | stored | + source, owner bytes, shared pools | the shared reservation, as for a token |

Exits HEL-606 added (the merge of 2026-12-27). All of them are after verification, so the unverified slot and the owner's
bytes are already released: that happens when the shared reservation is taken, before the first statement of the write
path, the mode read included. Each delivery counts once against the address and once against the source, however often it
is parsed again.

| HEL-606 exit after verification | Held until the answer | Noted for the owner |
| --- | --- | --- |
| mode or paths changed three times: busy `503` | the shared reservation | `refused`, with the busy text |
| merged columns or recorded paths past their limits: `422` | the shared reservation | `refused`, with its text |
| empty delivery in `incremental` mode: `200` | the shared reservation | `stored`, with no payload and no run; the page says "Received, no rows" because no delivery carries that time |
| secret replaced or removed before any try, or source gone: `401` | the shared reservation | nothing |

A refusing try rolls its transaction back, the secret's `last_used_at` and `stored` result included, so only the note
above remains.

The 4 slots limit a shared address to 4 divided by the time one body is held; `measurements.md` has the number for a 20 KiB event.
What remains: someone who gets GitHub to send 6,000 requests a minute from one address can stop other users' GitHub deliveries from it,
and four owners who all wait at their 8 MiB fill the pool, so signed deliveries get `503` meanwhile. One delivery
waits at most 3 s, but owners with many sources can keep it full for longer.

**D5. The secret.** V173:

```sql
webhook_signing_secrets(data_source_id text PK REFERENCES data_sources ON DELETE CASCADE,
  credential_id uuid NOT NULL UNIQUE REFERENCES connector_credentials ON DELETE CASCADE,
  created_at timestamptz NOT NULL, last_used_at timestamptz,
  last_result text CHECK (last_result IN ('stored', 'setup_check', 'refused')), last_result_at timestamptz, last_refusal text,
  last_limited_at timestamptz)
```

RLS ENABLE and FORCE with V170's owner policy, and `helio_privileged` grants. The value is a `connector_credentials` row named
`webhook:<sourceId>`, so key rotation covers it. It is a link table and not `config.credentialId` (the `s3` way) because the
secret arrives after create and HEL-606 edits the config. Deleting the credential removes the link; one shared action does
that by source id BEFORE the source row goes, in `DataSourceWriteOps.delete`, `WorkspaceTeardownRepository` and revoke. (A
trigger would run as the table owner under FORCE RLS with no user set, and fail a cascade.) User deletion cascades both.

`POST /api/data-sources/:id/signing-secret`: session only, guarded like token creation (`users FOR SHARE`, live session, source
lock), flag on, `no-store`, audited. GitHub: no body; Helio makes `helio_whs_` plus 32 random bytes and answers it once.
Stripe: `{secret}`, trimmed, `whsec_` plus printable ASCII, at most 255 characters; it is never echoed, and a bad body gets
fixed text because a parser's message quotes the value. A new secret replaces the old one at once; for Stripe that is gapless
inside its overlap, for GitHub the page says to paste it straight away and redeliver what failed. No master key: `503`, fixed
text, nothing written. `DELETE` revokes, also session only. A token route on a signed source, or this one on a token source, is `400`. `GET
.../ingest-token` serves both kinds: `active` means "has its credential", and signed sources add `lastResult`.

**D6. Setup check.** A VERIFIED request with `X-GitHub-Event: ping` answers `200 {rowCount: 0, receivedAt}`, records
`setup_check`, and writes no rows, columns or auto-run. The event header is not signed, but turning a captured delivery into
a ping only drops it.

**D7. The write** keeps HEL-604's transaction. Its re-check becomes "this credential is still the source's": the token hash, or
the signing row's `credential_id`, in one small sealed type, so `replaceWebhookDelivery` changes by one statement and HEL-606's
edits stay mergeable. After verification, a refusal of the content (`400`, `422`) or for capacity (busy `503`) records `refused` with
its fixed text in one statement. A `429` is kept apart in `last_limited_at` (written at most once a minute), because the next stored
event would overwrite it within seconds, and GitHub never sends the lost one again: the page shows both. A `503` because the
database failed cannot be recorded and is not. An unverified request never writes, so a stranger cannot fake a result.

**D8. Replays.** Stripe: refused outside 5 minutes; inside them a captured request can be sent again. GitHub signs no time, and
`X-GitHub-Delivery` is outside the signature, so checking it would only stop honest repeats; a captured request stays valid
until the secret is replaced. Capture needs TLS or an endpoint to be broken, and a captured token is worse: it signs anything.
Effect in `replace` mode: an old delivery replaces newer rows. In HEL-606's `incremental` mode it adds its rows again, and
repeating it pushes real rows out at the cap. Recognising repeats is HEL-609. Both are written in the docs.

**D9. Rows.** Nothing event-specific. With no row path one event is one row; Stripe `data.object` gives the object, GitHub
`commits` gives one row per commit. Events are chosen in the service: the page advises one event type per source, and
Stripe's Snapshot format, since Thin events hold only ids. GitHub's event name is only in a header, so it is not a column.
Specs run the docs' example bodies through ingest, preview and a run, and record their column counts against 1,000. Our 2 MiB is
below GitHub's 25 MB; larger events are refused with `413`.

**D10. Password reset** deletes signing secrets with ingest tokens. Whoever was signed in saw GitHub's secret, or could have
pasted their own as Stripe's, so either would let them keep writing. Audit count and notice text cover both.

**D11. Frontend.** `WebhookSourceForm` gains "Who sends the data?" (Your own system, GitHub, Stripe) and per-service row-path
hints. `ui/webhook/` gets a `signingServices.ts` registry (label, steps in the service's words, secret policy) and a signed
section; the token section is unchanged. Stripe's field is a password input kept in component state and cleared on save. The
page says a `401` in the service's own log means the secret does not match, since Helio never records an unverified request.
Until HEL-606 it says each delivery replaces the last, so an event stream keeps only its newest event.

## Risks / Trade-offs

- [30 deliveries a minute per source; a busy repository exceeds it and GitHub does not retry] → stated on the page; the env
  var raises it for all sources. Report to the driver.
- [Stripe retries a `422` for days and may turn the endpoint off] → the last result shows the reason.
- [GitHub and Stripe send every user's events from few addresses] → D4a. Watch the first-refusal log line once the flag is on.
- [Timing: a found row costs microseconds more than a missing one] → the decrypt and the HMAC always run, whatever was found; what
  is left is below network noise, and ids are random UUIDs.

## Migration Plan

V173 only, additive. V171 and V172 are other lanes' and unmerged. No code sets Flyway's `outOfOrder`, so a database that has run
V173 would refuse to start on a later V171 or V172: this change must merge after them, or be renumbered with them. Re-check on
`origin/main` before merge. Rollback: flag off; delete `webhook:%` credentials, drop the table.

## Planner Notes

Self-approved: precedence of `Authorization`; service fixed at create; secrets deleted on reset; no replay memory; 5 s, 32 MiB,
4 bodies, 64 KiB; D4a's 6,000 and 8 MiB. HEL-606: whichever merges second adapts; its mode text replaces ours on the page.

## Merge with HEL-606

HEL-606 merged first (with V171 and V172, so the merge-order concern above is closed: V173 is above both). What changed:

- **Write path.** `replaceWebhookDelivery` is gone. A verified signed delivery goes through `storeWebhookDelivery`, which now
  takes the `WebhookCredential` and calls its `claim` under the source lock on every try, for both credential kinds.
- **Config.** `WebhookSourceConfig(rootSelector, syncMode, service)`. Create takes `syncMode` and `service` together. The
  config edit still accepts only `syncMode`, and keeps `service`; a rename no longer writes the config.
- **Exits.** The second table under D4a.
- **Specs.** `webhook-ingest-source` now says what replaces and what adds by mode: Purpose, the credential re-check, service
  with `syncMode`, "Signed deliveries" (four new scenarios), the ping, and the signed page's "only the newest event is kept",
  which holds in `replace` mode only.
- **UI.** The form keeps both choices; for a service in `replace` mode it points to adding rows. A signed page shows HEL-606's
  stored and dropped rows and mode switch, with each service's own repeat note in `incremental` mode. Setting or removing a
  secret keeps the stored rows on the page.
- **Status.** `stored` is present for signed sources too.
