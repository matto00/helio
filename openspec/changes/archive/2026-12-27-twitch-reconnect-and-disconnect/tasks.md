## 0. Red first

- [x] 0.1 Write the failing backend and frontend tests of 1-3, save the runner's raw output as `.txt` under `red-run/`, and commit it before the implementation (or, if the hook refuses, commit the `.txt` alone and say so)

## 1. Backend

- [x] 1.1 `TwitchMessages`: the three read texts and two create texts of design D1, one place constant; `isMessage` / `isUpstream` unchanged in meaning; `TwitchMessagesSpec` covers each text, and that `isMessage` recognises each read text
- [x] 1.2 `SourceTwitchOps`: create's `400`s use the create texts
- [x] 1.3 `TwitchMessageSurfaceSpec`: the new texts on preview, refresh, dry run, step preview and the stored run error, the wrong-account text in full; add an editor of a shared pipeline who reads the same text
- [x] 1.4 `TwitchOAuthRoutes`: status without the flag check; `broadcasterId` in `TwitchGrantStatusResponse`, its schema and `shared-test-fixtures/twitch/wire.json` (both seam tests)
- [x] 1.5 Specs with the flag off: status `200` for a connected, a reconnect-needed and a never-connected user, Twitch sent nothing; start, create, infer, test still `403`; the callback still stores nothing; disconnect still revokes and deletes; a second user's grant is never answered

## 2. Source page

- [x] 2.1 `returnRecord.ts`: the `sourcePage` shape (id and name, UUID checked, path built by the reader); Twitch saver and notice text; tests for a non-UUID id, `//host`, a stored path being ignored, another user, an old record
- [x] 2.2 `TwitchConnectionNotice` with every row of the D3 table; status re-read after a failed preview or refresh; keyed by source id; tests for each row
- [x] 2.3 Mount it in `SourceDetailPanel` (file stays at or under 400 lines)
- [x] 2.4 `useOAuthReturn`: back to the source page on success and failure; flag off clears silently as today

## 3. Settings

- [x] 3.1 `TwitchAccountSection` in Settings (D5): shown only with a grant row or a failed status read; effect text before the button; confirm, focus, failure; tests for flag on and off, reconnect needed, never connected
- [x] 3.2 The hash link `/settings#connected-accounts` scrolls to the section
- [x] 3.3 The Add source form shows the effect text while connected

## 4. Browser checks

- [x] 4.1 `e2e/hel2283-*.spec.ts` (per-test users, no call to Twitch): reconnect from the source page and back (success, declined); flag off: source page text and link, Settings disconnect against the real backend with the grant row gone afterwards; never connected: no section
- [x] 4.2 Both themes at 1280 and 390 px: no horizontal overflow, keyboard only for Reconnect and Disconnect, controls found by accessible name; screenshots saved as evidence
- [x] 4.3 Update `e2e/hel2257-twitch-source.spec.ts`: status with the flag off is `200` with nothing connected

## 5. Docs and gates

- [x] 5.1 `.claude/skills/helio-api-contract/SKILL.md` Twitch entry, `docs/feature-flags.md` Twitch section (status answers while off, where to reconnect and disconnect; the HEL-2283 precondition is met), `frontend/src/features/settings/README.md`, the session-storage allowlist reason
- [x] 5.2 Mutation checks recorded: the flag check put back on status, the UUID check removed, the wrong-account comparison made on login, the status re-read removed, each turns a named test red
- [x] 5.3 Lint, typecheck, format, schema drift, OpenSpec hygiene, Scala quality, full jest, the Twitch backend specs and `testFull` in shards

## Standing Constraints

- [C1] Twitch itself is never called and no real credential is used: backend specs use `FakeTwitch`, browser specs stub the consent page. Every fake server binds port 0 on loopback.
- [C2] No database migration.
- [C3] Red first: the failing runs are recorded as raw `.txt` and committed before the implementation; guards are proven by a mutation.
- [C4] Local only: no push, no PR, no final gate and no merge until the driver gives a slot.
- [C5] Google Sheets behaviour and texts stay as they are.
