## Standing Constraints

- [C1] OWNER: tokens are encrypted, refreshed and can be disconnected; no token, code, verifier or client secret appears in a response, a log line or an error.
- [C2] OWNER: `twitchSource` is off for every tier. Off means no tile, no connect, no create, no config edit and no read; existing sources and data are kept.
- [C3] Never call the real Twitch service. Every test uses a local fake on loopback port 0. No Twitch app or account is created or asked for, and no agreement is accepted.
- [C4] Migration V171 only. Its source type list is V170's (with `webhook`) plus `twitch`. The number is re-checked on origin/main right before the merge.
- [C5] At most one refresh per grant at a time, across instances, held from before the call until the new tokens are written, with a bounded wait and no database connection held during a Twitch call (design D5).
- [C6] Extractions from the Google Sheets code are behaviour-preserving; existing Sheets specs stay unedited except for import paths and the exact flag maps in `FeatureFlagSheetsRoutesSpec` (they gain `twitchSource`).
- [C7] Red first: the failing run is saved whole by the runner as .txt and committed before the implementation. Every file this change creates or grows stays at or under about 400 lines.
- [C8] No chat data, no seconds-level schedules, no starter dashboard, no MCP create tool, no Twitch logo, no deploy or production change.
- [C9] Each token validation is claimed in the database; checks are spread out; a network failure or 5xx never costs a user their grant (design D6).
- [C10] `twitchSource` must not be on in a release without HEL-2265 (saved rows deleted with their pipeline, on main); the design, the PR and docs/feature-flags.md say so. Nothing promises more than deletion with the whole pipeline (HEL-2272). Pipeline deletion itself is not changed here.

## 1. Red first

- [x] 1.1 Local Twitch fake (token, validate, revoke, streams, followers; rotates refresh tokens and refuses a reused one), port 0
- [x] 1.2 Failing specs for sections 2 to 5; commit the raw red run

## 2. Backend: grant

- [x] 2.1 V171 (D3) with the explicit `helio_privileged` GRANT; its non-superuser spec runs the validation claim as `helio_privileged` with default privileges removed; RLS guard entries
- [x] 2.2 Shared OAuth state store taking a table name; Sheets uses it
- [x] 2.3 `TwitchHttp` (D7) and `TwitchTokenClient` (exchange, refresh, validate, revoke); redacted `toString`s
- [x] 2.4 `TwitchGrantRepository`: store, lease claim, store refreshed, mark reconnect needed, remove, validation claims
- [x] 2.5 `TwitchTokenProvider` (D5, D6) and `TwitchTokenValidationActor`
- [x] 2.6 Grant service, routes, wiring, settings, `Main`; exact callback path in the public tree

## 3. Backend: source

- [x] 3.1 `TwitchSource`, config, codec, `DataSourceKind.Twitch`, registry metadata, payloads, response, JSON schemas
- [x] 3.2 `TwitchConnectorDriver` and the dataset readers with constant schemas (D2, D7)
- [x] 3.3 `SourceTwitchOps` (create, refresh, preview; infer and test refused), config-edit refusal, `answerCreate`
- [x] 3.4 Every kind arm next to `s3` (fresh `git grep`), engine and sample loads, cost estimator, every Twitch message recognised by `isLimitError` through `TwitchMessages.isMessage`, the two upstream ones by `isBusyError` through `TwitchMessages.isUpstream` (D7)
- [x] 3.5 Flag, refusal, readiness, exact flag-map fixtures; brand entry directly before `google_sheets`, the narrowed provider rule in `violations` with a test for both sides (D10)
## 4. Frontend

- [x] 4.1 Extract the provider-neutral grant hook, panel and return record; Sheets on them
- [x] 4.2 Twitch grant service, return handling for `?twitch=`, session storage allowlist and sign-out reset
- [x] 4.3 `TwitchSourceForm`, `BRAND_FORMS.twitch`, icon key, labels, list and detail rendering, privacy and disconnect wording (D8)

## 5. Tests

- [x] 5.1 Connect: success, declined, bad, expired or foreign state, missing scope, wrong client id, PAT 403, signed out, simultaneous first grants
- [x] 5.2 Refresh: expired token refreshes unseen; 8 reads over two providers with separate database pools make exactly one refresh call and all succeed; disconnect during refresh; store retry; read deadline passed but refresh stored
- [x] 5.3 Process death: the holder stops after Twitch rotates and before the store; after the lease expires the next read ends at "reconnect", and the read after it sends no request
- [x] 5.4 Revoked grant gives the reconnect message on this and later reads; a 400 or 403 about the client keeps the grant. A real run over each of revoked, not connected, wrong account, rate limited, unavailable and unreadable answer ends with that message in its `errorLog`, never "Pipeline execution failed". A source preview, a refresh, a dry run and a step preview show the same text, with 422 for the first four and 503 for the last two
- [x] 5.5 Validation: two instances, a slow fake and a full batch give exactly one validation per token; a backlog of 120 drains at most 50 a pass; on read; a read right after a failed check makes its own check and succeeds; a waiting read fails with a check that got a 5xx or a timeout; several reads on two instances waiting on one check that gets a 401 make one refresh and all return rows, or all get the reconnect message when that refresh token is refused; a late 200 does not touch a replaced grant; 401 then one refresh; 5xx and timeout keep the grant and retry; expired tokens skipped; flag off for the owner's tier or no settings, no calls; RLS as a non-superuser
- [x] 5.6 Datasets: live, offline, zero followers, 100 cap, missing fields; schema equal live and offline, and equal to what a run's rows hold; follower id and login never stored
- [x] 5.7 429 within bounds, 429 beyond bounds, 503, 5xx, timeout, redirect, oversize body
- [x] 5.8 Token-leak spec at DEBUG over every path, success and failure
- [x] 5.9 Flag off: brand hidden, 403s with zero outbound calls, owner-off read refused in preview, refresh, sample and run; rows kept; disconnect works
- [x] 5.10 Disconnect leaves no grant or credential row; the first account-deletion guarantee of D8; another account is refused by a pinned source
- [x] 5.11 Jest for the form, return landing and gating; a seam fixture read by both sides; e2e `hel2257-twitch-source` (flag off, form, light, dark and phone)
- [x] 5.12 The second account-deletion guarantee of D8, with HEL-2265 merged in (a real run saves follower rows; delete the pipelines, then the user; nothing is left)

## 6. Docs

- [x] 6.1 The `SourceReadRefusal` header comment and the api-contract line on busy refusals (503 is no longer server capacity only); connectors README, helio-api-contract and helio-env-vars skills, docs/feature-flags.md with the owner's steps and the rule that the flag needs a release with HEL-2265, secrets and user-reference inventories (the latter also corrects its two HEL-1301 references to HEL-562)
- [x] 6.2 After merging main: refresh the `connector-registry` delta for `webhook`
