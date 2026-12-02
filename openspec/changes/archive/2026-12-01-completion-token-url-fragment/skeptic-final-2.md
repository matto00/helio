## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: 9ef1290871f01b8653b904d4a07534712ccde2b8. Base resolved live with `resolve-review-base.sh`: 3311f85c5de30b716abcfc5d2405e4c3b4f3bf53.

Evidence refs are under `/home/matt/Development/helio/.concertino/runs/HEL-1925/evidence/.concertino/scratch/HEL-1925/`.

### What I verified (with evidence)

- **Spawn guard:** `READY ambient=/home/matt/Development/helio branch=bug/completion-token-url-fragment/HEL-1925`.

- **Diff, read in full.** The code delta since round 1 is commit 9ef129087, in `ConnectorCompletionPage.tsx`:
  - `incoming` is computed from the location on every render.
  - When `incoming` is non-empty and differs from `token`, `setToken(incoming)` runs during render. This is React's supported pattern for adjusting state when props change.
  - The strip effect is keyed on the `incoming` value.
  - The form moved into `CompletionForm`, rendered with `key={token}`. A new token therefore remounts the form with fresh `shape`, `credential` and `submitStatus`, and the lookup runs again.
  - The token stays in memory only; nothing writes it to storage.
  - New tests: two unit tests (a same-tab adopt, and a reset for a different token), one e2e (same tab), and the spec scenario.
  - Round 1's non-blocking note was also fixed: `tokenFromLocation` now uses `||`.

- **No other minter or reader of `?token=`.** I ran `git grep` for `connectors/complete`, `completionUrl` and `connectors/pending`.
  - `helioApi.ts:505` is the only minter.
  - The page is the only reader.
  - `e2e/hel1923` still opens a legacy `?token=` link. That is valid, because legacy links are still accepted.
  - The baseline spec line `openspec/specs/.../connector-completion-token/spec.md:183` is replaced by the MODIFIED delta at archive.

- **Green, re-run fresh by me:**
  - Root jest, seam and connector handlers: 13/13 (scratch `skeptic2-green-mcp.txt`).
  - Frontend `ConnectorCompletionPage`: 13/13 (`skeptic2-green-page.txt`).
  - e2e `hel1010` + `hel1923`, dev project, 2 workers, lane DB `helio_hel1925`: 5/5 (ref `skeptic2-e2e-green.txt`).
  - eslint with zero warnings, prettier and typecheck: all exit 0.

- **Cycle-2 red, verified by me.** I checked out fdd99ebde's page with the HEAD tests and then restored it; the tree was clean afterwards.
  - Exactly the 2 new tests fail: "reads, not discards, a fragment link opened in a tab already showing the page" and "resets a half-filled form when a different token arrives in the same tab".
  - Ref `skeptic2-red-cycle2.txt`.

- **My own mutation.** I dropped `key={token}`. The reset test fails, 1 of 13. Ref `skeptic2-mut-nokey.txt`.

- **Round-1 defect, retested live** on port 7357 with the lane DB:
  1. Opened the bare `/connectors/complete` and set `window.__sk`.
  2. Navigated to `#token=bogus-skeptic-r2`.
  3. The marker survived, so this was a same-document navigation.
  4. The URL was stripped to `/connectors/complete`.
  5. The console shows `POST /api/connectors/completion/lookup` returning 400.
  6. The card shows "This completion link is invalid or has expired."

  The token is now adopted, not discarded. Screenshot ref: `skeptic2-sametab-invalid-a.png`.

- **History:** after a same-tab fragment navigation, `goBack()` lands on the bare `/connectors/complete`. No back/forward entry keeps the token.

- **AC1** (no token in a path or query sent to any server): met.
  - The e2e records every request on every host, including a positive control on the document request.
  - The legacy link's own document request is the documented, unavoidable exception for links already issued.

- **AC2** (seam): met.
  - The shared fixture contains `+`, `/` and `=`.
  - It is asserted against the real `createPendingConnector`, and the real page passes the exact token to the lookup.

- **AC3** (issued links keep working): met. A legacy `?token=` link is read and then stripped, in both the unit test and the e2e.

- **UI:** the only visible change is one line of copy in the existing `auth-card__subtitle`. There is no new styling.
  - Dark theme, invalid alert: `skeptic2-sametab-invalid-a.png`.
  - Light theme, missing-token copy: `skeptic2-missing-light.png`.
  - Both use the shared auth-card treatment. The longer subtitle wraps cleanly and is consistent with the sibling auth screens.
  - The only console errors are the expected logged-out `401` on `/api/auth/me` and the `400` from the bogus-token lookup.

- **Servers:** stopped with `stop-servers.sh` (`STOPPED ports=7357,10264`). The browser theme was restored to its original `dark`.

### Verdict: CONFIRM

### Non-blocking notes

- **Re-pasting the same token in the same tab** gives `incoming === token`, so the form is left as it was (no remount) and only the URL is stripped. This is reasonable behaviour.
- **The PR body must still state:**
  - the deploy order: frontend release before the owner-only `deploy-mcp.sh`;
  - the HEL-1861 overlap;
  - the legacy-link residual: the document request for a `?token=` link still reaches the host until those links expire.
- **Evidence ordering:** no claim here rests on mtime ordering, and there is no gate defect.
