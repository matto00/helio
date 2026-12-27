## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed at ad0146af533a721490efdd2c36197394d4346406, base eafddcf19df5bb3bffc50d16fb0291ffd7d7cb20 (resolved live).
Raw output is under `/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/.concertino/scratch/HEL-2283/` (`ev-*.txt`).

### Phase 1: Spec Review — PASS
Issues: none.

- Both functional acceptance criteria hold in the running app; the third (both themes, 1280 and 390) was checked, with the finding in Phase 2.
- Read texts, create texts, status while off, `broadcasterId`, the return record, the notice table (D3) and the Settings section (D5) match the design and spec deltas.
- C1 to C5 are honoured: no migration, no Twitch request seen in any browser probe, Sheets code and texts unchanged, red runs committed
  before the implementation (backend 11 failures, frontend 21, text changes 2).
- The two `-n` commits (e2f1c066a, e23c297ff) are disclosed in their messages, with the reason, and hold only `.txt`.

### Phase 2: Code Review — FAIL

Gates run by me:

| Gate | Result |
| --- | --- |
| lint, typecheck, format:check, check:e2e-types, check:schemas, check:openspec, check:tokens, frontend build | all exit 0 |
| `npm test` (full) | 1431 + 14072 passed, 0 failed |
| `testOnly *Twitch*` | 14 suites, 110 passed, 0 failed |
| e2e `hel2283` + `hel2257` against the real backend, flag on for owner tier | 23 passed |

`testFull` was not repeated: `git diff db44a147d HEAD -- backend schemas shared-test-fixtures` is empty, and the eight saved shards each
report `failed 0` (16270 tests in all). The five saved mutation runs fail the tests that `changed-files.md` names.

Issues:

1. **DESIGN.md §3, "The 44px touch floor" [mechanical].** The controls this change adds do not reach a 44px touch target at 390 px, and have no
   `::after` expander. Measured with `elementFromPoint` on a touch context (`ev-tap.txt`):
   - Reconnect Twitch: 28px painted, 28.5px hit. `frontend/src/features/sources/twitch/TwitchConnectionNotice.tsx`, both buttons (Retry, and Connect/Reconnect).
   - Disconnect: 32px painted, 32.5px hit. `frontend/src/features/settings/ui/TwitchAccountSection.tsx`, both buttons (Retry, Disconnect);
     `TwitchAccountSection.css:24` has no touch rule.

   The neighbouring Preview button, the MFA buttons and the shared `ConfirmInline` have the same gap. That is older and not part of this change. The newest neighbour
   (`WebhookDeliverySection.css:188`) does follow the rule.

### Phase 3: UI Review — PASS
Issues: none beyond the one above.

Checked in the running app, with my own probes as well as the spec:

- Access revoked after the page opened, then a **real** preview: `422` with the new text, and Reconnect Twitch appears without a reload.
- Start answering a real `503`: "Twitch is not available yet."; focus stays on the notice.
- Status failure, then Retry by keyboard, on both pages: focus goes to the button that follows. A failed disconnect says so, keeps the button and its focus.
- Never connected, another account, and another account with 25-character logins: correct texts, no horizontal overflow at 1440, 1100, 768, 390 and 320.
- Altered return record: a non-UUID id beside a local path, another user's record and a 16-minute-old record all stay on `/home`. A good record lands on
  `/sources/<id>`. A source deleted meanwhile lands on "Source not found".
- Flag off: preview refused with the off text, no Connect or Reconnect, the Settings link scrolls to the section, and a direct open of the hash does too.
- Real `DELETE` with the flag off: grant and credential rows gone.
- No page errors. The console shows only the browser's own lines for refused requests (401 before sign-in, and the statuses I caused).
- Next to the webhook source page and the Beta access and token sections, in both themes: same surfaces, type sizes, row grid and button heights.

### Overall: FAIL

### Change Requests

1. Give the new buttons a 44px touch target without changing their painted size. Add the existing `tap-expand-44` class
   (`frontend/src/shared/ui/tapTarget.css`) to both buttons in `TwitchConnectionNotice.tsx` and both in `TwitchAccountSection.tsx` (or write the same
   gated `::after` pair in the two stylesheets). Do not change `.source-detail-panel__preview-btn` itself, which other source pages use. Prove it red first: in
   the 390 px cases of `e2e/hel2283-twitch-reconnect-disconnect.spec.ts`, assert the hit extent of Reconnect Twitch and Disconnect with the helper in
   `e2e/support/touchTargetProbe.ts`, using the tolerance DESIGN.md §3 allows (just under 44).

### Non-blocking Suggestions

- `e2e/hel2283-twitch-reconnect-disconnect.spec.ts:236`: the test is named "Settings and the source's page with a revoked grant" but opens only Settings. Rename it, or
  also open the source page with the flag off, which is where "Helio still has your Twitch account ... on record." is shown. Only jest covers that text now.
- The shared `ConfirmInline` buttons are 25px high to a touch at 390 px, and `.source-detail-panel__preview-btn` is 28px wherever it is used. Both predate this change: a possible follow-up.
- Commit trailers name Sonnet; the lane brief asked for the Opus 5.6 line.
