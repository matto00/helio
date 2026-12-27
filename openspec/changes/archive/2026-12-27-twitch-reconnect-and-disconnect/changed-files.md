# Changed files

Backend

- `backend/src/main/scala/com/helio/domain/connectors/TwitchMessages.scala` - read texts name the source's page (one private place clause); two create texts name Add source.
- `backend/src/main/scala/com/helio/services/sources/SourceTwitchOps.scala` - create's `400`s use the create texts.
- `backend/src/main/scala/com/helio/api/routes/twitch/TwitchOAuthRoutes.scala` - status answers while the flag is off and carries `broadcasterId`.
- `backend/src/main/scala/com/helio/api/protocols/auth/AuthProtocol.scala` - `broadcasterId` on `TwitchGrantStatusResponse`.
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala` - comment only: the status is no longer among the refused actions.
- `schemas/auth/twitch-grant-status-response.schema.json`, `shared-test-fixtures/twitch/wire.json` - the new field.
- `backend/src/test/scala/com/helio/{api/routes/twitch/TwitchConnectSpec,api/routes/twitch/TwitchMessageSurfaceSpec,api/protocols/sources/TwitchWireSeamSpec,domain/connectors/TwitchMessagesSpec}.scala` - texts, shared-pipeline editor, create refusals, status while off, revoke and credential removal while off.

Frontend

- `frontend/src/features/sources/oauthGrant/returnRecord.ts` - third record shape `sourcePage` (UUID checked, path built by the reader), only for a reader that asks.
- `frontend/src/features/sources/twitch/twitchReturnState.ts` - Twitch reads the shape; saver and success text.
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.tsx` / `.css` - the source page's notice (design D3).
- `frontend/src/features/sources/hooks/sourceReadFailures.ts` - a failed preview or refresh tells the notice to read the status again.
- `frontend/src/features/sources/hooks/useSourcePreview.ts`, `frontend/src/features/sources/ui/EmptySchemaAffordance.tsx` - one report call each.
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx` - one import and one element.
- `frontend/src/features/sources/twitch/{twitchGrantApi,twitchDisconnectText}.ts` - the shared grant wiring and effect text.
- `frontend/src/features/sources/twitch/TwitchSourceForm.tsx` - uses both; shows the effect summary while connected.
- `frontend/src/features/sources/twitch/twitchGrantService.ts` - `broadcasterId?`.
- `frontend/src/features/settings/ui/TwitchAccountSection.tsx` / `.css`, `SettingsPage.tsx` - Settings > Connected accounts (D5).
- `frontend/src/shared/session/sessionStorageAllowlist.ts` - reason covers the new record shape.
- `frontend/src/shared/session/sessionModuleStateAllowlistRest.ts` - the listener set of `sourceReadFailures`, with its reason.
- `frontend/src/features/{sources/twitch,settings/ui}/*.test.ts(x)` - new and extended tests.

Browser specs and docs

- `e2e/hel2283-twitch-reconnect-disconnect.spec.ts` - new.
- `e2e/hel2257-twitch-source.spec.ts` - status with the flag off is `200` with nothing connected; start is `403`.
- `e2e/hel1774-modal-scroll-settings.spec.ts` (new), `e2e/hel1774-modal-scroll-shell.spec.ts` - `mfa-enroll` is its own group with its own user: Settings now asks the Twitch grant status (twice under StrictMode), which took "shell" from 90 to 92 requests against a budget of 90.
- `.claude/skills/helio-api-contract/SKILL.md`, `docs/feature-flags.md`, `frontend/src/features/settings/README.md` - contract and where to act.

## Mutation checks

Each was applied, run, and reverted. Raw output: `.concertino/runs/HEL-2283/evidence/mutation-N.txt` (main checkout).

| # | Mutation | Red |
| --- | --- | --- |
| 1 | flag check put back on status | `TwitchConnectSpec`, 4 tests of "the grant status while the flag is off" |
| 2 | UUID check removed | `twitchReturnState.test.ts`, 6 "reads nothing for the id ..." |
| 3 | wrong account compared on login | notice: "says nothing ... even after a rename", "claims no wrong account ..." |
| 4 | status re-read removed | notice: both "reads the status again after a failed ..." |
| 5 | Settings section shown without a grant row | section: both "never connected" cases and the older-backend `403` |
| 6 | gap removed above the new buttons (both stylesheets) | `hel2283` spec at 390 px: the three "expander covers no neighbour" checks |

The new buttons take the 44px touch floor from the shared `tap-expand-44` class (evaluation 1); painted sizes are unchanged.

Mutation 3 first left the rename test green: it read "nothing shown" before the status answer was applied. The wait was fixed in both
component test files and mutations 2 to 5 were run again.

## Every path

- `.claude/skills/helio-api-contract/SKILL.md`
- `backend/src/main/scala/com/helio/api/protocols/auth/AuthProtocol.scala`
- `backend/src/main/scala/com/helio/api/routes/twitch/TwitchOAuthRoutes.scala`
- `backend/src/main/scala/com/helio/domain/connectors/TwitchMessages.scala`
- `backend/src/main/scala/com/helio/services/auth/AuthRefusal.scala`
- `backend/src/main/scala/com/helio/services/sources/SourceTwitchOps.scala`
- `backend/src/test/scala/com/helio/api/protocols/sources/TwitchWireSeamSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/twitch/TwitchConnectSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/twitch/TwitchMessageSurfaceSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/TwitchMessagesSpec.scala`
- `docs/feature-flags.md`
- `e2e/hel1774-modal-scroll-settings.spec.ts`
- `e2e/hel1774-modal-scroll-shell.spec.ts`
- `e2e/hel2257-twitch-source.spec.ts`
- `e2e/hel2283-twitch-reconnect-disconnect.spec.ts`
- `frontend/src/features/settings/README.md`
- `frontend/src/features/settings/ui/SettingsPage.test.tsx`
- `frontend/src/features/settings/ui/SettingsPage.tsx`
- `frontend/src/features/settings/ui/TwitchAccountSection.css`
- `frontend/src/features/settings/ui/TwitchAccountSection.test.tsx`
- `frontend/src/features/settings/ui/TwitchAccountSection.tsx`
- `frontend/src/features/sources/hooks/sourceReadFailures.ts`
- `frontend/src/features/sources/hooks/useSourcePreview.ts`
- `frontend/src/features/sources/oauthGrant/returnRecord.ts`
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.css`
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.test.tsx`
- `frontend/src/features/sources/twitch/TwitchConnectionNotice.tsx`
- `frontend/src/features/sources/twitch/TwitchSourceForm.test.tsx`
- `frontend/src/features/sources/twitch/TwitchSourceForm.tsx`
- `frontend/src/features/sources/twitch/twitchDisconnectText.ts`
- `frontend/src/features/sources/twitch/twitchGrantApi.ts`
- `frontend/src/features/sources/twitch/twitchGrantService.ts`
- `frontend/src/features/sources/twitch/twitchReturnLanding.test.tsx`
- `frontend/src/features/sources/twitch/twitchReturnState.test.ts`
- `frontend/src/features/sources/twitch/twitchReturnState.ts`
- `frontend/src/features/sources/ui/EmptySchemaAffordance.tsx`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/shared/session/sessionModuleStateAllowlistRest.ts`
- `frontend/src/shared/session/sessionStorageAllowlist.ts`
- `schemas/auth/twitch-grant-status-response.schema.json`
- `scripts/e2e-backend.sh`
- `shared-test-fixtures/twitch/wire.json`
