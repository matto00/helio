## Standing Constraints

- [C1] V173 is the only migration, additive, no data DML; RLS ENABLE + FORCE, proven through the real chain as a non-superuser; number re-checked on origin/main before merge.
- [C2] No answer before a verified signature depends on the source; every verification failure is the token path's byte-identical 401.
- [C3] A signing secret appears only in its creation (GitHub) or its request (Stripe): never in a log, error, audit row, other response, Redux, storage or URL; stored only encrypted.
- [C4] Unverified requests write nothing, take nothing from the shared read pools and spend no per-source limit.
- [C5] Token webhooks behave exactly as before: the existing HEL-604 specs pass unedited, except constructor arguments.
- [C6] `webhookSource` stays off for every tier; only GitHub and Stripe; GitHub and Stripe are never called; test secrets are made up and joined from parts, so no secret scanner sees one.
- [C7] Red first with raw output committed as .txt; each guard has a mutation shown red; no source file created or grown past ~400 lines.

## 1. Red first

- [x] 1.1 Write the failing specs of 4.1 to 4.4 against stubs; verify by committing the raw red run as `red-run/*.txt` before implementation code

### Backend

## 2. Backend

- [x] 2.1 V173 (D5); update `docs/secrets-inventory.md`, `docs/user-reference-inventory.md`, `docs/dev-data-teardown.md`; verify a non-superuser migration spec passes
- [x] 2.2 `service` in `WebhookSourceConfig`, payload, codec and schemas, checked at create; verify the create and schema seam specs
- [x] 2.3 `WebhookSignatureScheme`, its GitHub and Stripe objects and registry (D1, D6), pure; verify with GitHub's vector and an openssl-signed Stripe vector
- [x] 2.4 Repository: link upsert under the session guard, status, revoke, delete-by-source, privileged lookup with the encrypted payload, `last_result` (D5, D7); a replacement repoints the link BEFORE deleting the old credential (cascade) and clears the last result and limit time; every status write is keyed on `credential_id`; verify its spec
- [x] 2.5 The shared credential delete wired into source delete, teardown and password reset, with audit count and notice text (D10); verify those specs
- [x] 2.6 `UnverifiedBodyPool`, the flat-array body reader and its use by the token path too (D4); copy to an exact-size array when the body is much shorter than the array, since the body reservation ends before the parse; verify unit specs on heap per chunk size, a short undeclared body, and release at every outcome
- [x] 2.7 Signed admission and verification in its own service, the credential type in the write, setup check (D2, D3, D6, D7); verify the route specs
- [x] 2.8 Owner routes, `503` without a master key, status fields (D5); verify the route specs
- [x] 2.9 helio-api-contract skill, connectors README, webhook docs with the replay text of D8; verify `check-schema-drift`

### Frontend

## 3. Frontend

- [x] 3.1 Types, service calls and the `signingServices` registry (D11); verify typecheck
- [x] 3.2 The service choice and hints in `WebhookSourceForm`; verify its Jest spec
- [x] 3.3 The signed section: steps, secret controls, last result, flag off, loading and error states, per DESIGN.md; verify its Jest spec
- [x] 3.4 Replace the "senders that only sign are not supported" texts in the form and token section; verify Jest

### Tests

## 4. Tests

- [x] 4.1 Schemes: both vectors, one changed byte each, two `v1`, `v0` only, 300 and 301 s both ways, unknown entries, repeated `t`, duplicate headers, bad hex; mutations: compare `v0`, drop the time check, drop the dot
- [x] 4.2 Uniformity: real, other-service, token, unknown and flag-off sources byte-identical at each of 401, 408, 413, 415, 503; ids `%00`, 4,000 characters and a word are 401 with no ERROR; one undecryptable secret is 401 and logged; no master key and failed lookup 503; `Authorization` precedence; mutation: look the source up before the type check with a distinct answer
- [x] 4.3 Exposure: full unverified pool leaves token and REST reads working, 1-byte chunks on a real server, a sender stalled after a few bytes holds 64 KiB, per-network cap (IPv6 /48), every outcome releases, no DB write and no per-source count when unverified; mutations: use the shared pools, go back to `_ ++ _`
- [x] 4.4 Secrets: RLS as a non-bypass role, rotation job re-wraps it, replace and revoke mid-body, source delete, teardown, user delete and reset leave no credential row, redaction over responses, audit and logs at every level, malformed secret bodies
- [x] 4.5 Status: refused reason, `429` kept after a later stored delivery and written at most once a minute, busy `503`. Rows: GitHub's and Stripe's documented example bodies through ingest, preview and a run, with and without a row path; ping changes nothing; record column counts in `measurements.md`
- [x] 4.6 Measure verification time at 2 MiB, and heap with the unverified pool full of 1-byte-chunk bodies against 32 MiB; record in `measurements.md`
- [x] 4.7 e2e `hel2271-signed-webhook`: flag off; GitHub and Stripe set-up, a delivery signed in the spec by plain HTTP, ping, last result, both themes at 1280 and 390

## 5. Amendment D4a (security review)

- [x] 5.1 Red first: owner A at quota with waiting verified deliveries, owner B's delivery from the same address accepted at once; owner A's waiting bytes capped; 601 verified from one address in a minute; verify by committing the raw red run
- [x] 5.2 Slot released at verification, per-owner byte cap, both releases idempotent on every outcome; verify unit and route specs, with a mutation for each
- [x] 5.3 Policy `webhook_signed_ingest` and `WEBHOOK_SIGNED_INGEST_IP_LIMIT`, chosen by the request alone, documented in the helio-env-vars skill; verify the limiter specs
- [x] 5.4 Measure how long a 20 KiB signed delivery holds its slot and the rate that gives for one address; record in `measurements.md`
- [x] 5.5 Second review: per-source limit first and once, whole hold released before any statement, `429` note decided in memory; red first with a slow database and an owner over the byte cap (pool bytes back at once, another owner accepted, statements bounded); every row of D4a's exit table checked; verify specs and a mutation per rule
