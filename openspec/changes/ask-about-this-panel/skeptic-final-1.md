## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `99cd0315cb3746885389df22e3a8d417b7bebf46`. The review base was resolved live with `resolve-review-base.sh`:
`4799355b851b2571fdff65f9fb0630f5010e2a47`, which is `origin/main` after a fresh fetch. `origin/main` is an ancestor of HEAD.
HEL-2028 (the `group` panel kind) is not on main, so D3's group case does not apply yet.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/ask-about-this-panel/hel-2031`.

**Backend code (read in full from the diff).**
- `AskRoutes.scala:79-81` adds `POST dashboards/:id/panels/:panelId/ask`. It goes through the same `askRoute` as the other two routes, so the order is unchanged: `access.gate`, then 503, then body, then `chatAccess.guard` (tier), then `checkConverseCap` (charge), then the model call. The dashboard gate therefore runs before any charge or model call.
- `AskAccess.panelSnapshot` runs `dashboardGate`, then `dashboardSnapshot`, which lists only this dashboard's live `OutputPanel`s. It keeps the one `ScopedOutput(oid, Vector(thatPanel))` whose panel id matches, and otherwise returns `unknownDashboard`. This gives one Output through one panel. A non-Output panel, a panel on another board, an unknown panel and a removed Output all get the same not-found by construction.
- `resolve` sends `PanelScope` to `panelSnapshot`, and all three tool paths in `AskToolExecutor` (lines 37, 63, 78) call `access.resolve` on every call. `rows` sends `PanelScope` to `dashboardRows` with that panel only, so filters use that panel's own controls.
- No other `match` on `AskScope` exists in `src/main` (checked with grep), so there is no missed case.

**Backend gates, run fresh on the lane DB.** I ran `sbt testOnly` on `AskPanelScopeSpec`, `AskGranteeRlsSpec` (which includes the panel case under the NOBYPASSRLS pool), `AskSeamSpec` and `ExistenceNotLeakedRoutesSpec`:
`Tests: succeeded 91, failed 0` across 4 suites, with `[hel1468-guard] failed=0 aborted=0`. Afterwards `git status` showed no fixture change, so the committed `shared-test-fixtures/ask/*.json` match what the real panel route writes. The fixtures are also checked against the board route for a one-Output board.

**Live route probe** (keyless backend on 10370, my throwaway owner):
- Output panel: `503 {"message":"Ask is not configured"}`. The gate admitted me, then the keyless 503 answered.
- Text panel, unknown panel, unknown dashboard: each `404 {"message":"Dashboard not found"}`, byte-identical.

**Frontend code.**
- The scope type is now `panel | output`. The `kind === "panel"` rewrite reaches every former board-scope site:
  - `AskAnswerCard` (`perPanel` and `insightPanelId`)
  - `useAskPin` (owner placement)
  - `askService` (`askPath`)
  - `useAsk` and `AskPanel`, through the shared `askScopeKey`
- `PanelCardHeader` shows the item only when `openPanelAsk && !removed && getOutputId(panel) !== null`, placed before Delete, or last for a viewer.
- The `data-panel-actions-for` attribute is set on the trigger `button` through `ActionsMenu.triggerAttributes`.
- `usePanelAskState` keeps a stable opener (`useCallback`, `[]`).
- The `E` shortcut now requires `e.target.closest("dialog")` to match `.panel-detail-modal`.
- The meta row and command bar lose only the Ask control and its kebab items. The assistant button and "Refine with AI" are unchanged (HEL-2032's scope is untouched).

**Frontend gates, run fresh.**
- jest over `features/ask`, `PanelCardHeader`, `detailModal`, `CommandBar`, `dashboardMeta` and `PublicDashboardViewerPage`, 3 workers: `59 passed / 358 tests passed`.
- `npm run typecheck`: clean.
- `npm run lint` (`--max-warnings=0`): clean.

**e2e against a KEYLESS backend.** I ran `stop-servers.sh`, then `e2e-backend.sh lane-start` with an empty `ANTHROPIC_API_KEY` and `DATABASE_URL=…/helio_hel2031`, then `start-servers.sh` reused that backend for the frontend, and `assert-phase servers` returned PASS. I ran the 3 `hel1746-ask-ui-*` specs, `hel1781-ask-shared-dashboard` and both `hel1773-viewer-grantee-*` specs with 2 workers: `29 passed (1.7m)`.

**Running app, shared MCP browser on port 7463** (no stray dialog; page confirmed on 7463).
- **Desktop 1280, light.**
  - The toolbar has no Ask. The Total panel's ⋮ menu reads Rename, Customize, Duplicate, Ask about this panel, Delete.
  - The text panel's menu has no ask item.
  - Submitting sent exactly `POST /api/dashboards/<d>/panels/459d8014…/ask`, which is the Total panel. The 503 shows the existing "Ask is unavailable right now." error with Retry.
  - Escape returned focus to `button[aria-label="Total panel actions"][data-panel-actions-for=459d8014…]`.
  - The only console error is the expected 503 network line.
- **Desktop, dark.** The same menu and drawer. Parity holds.
- **390 px, dark and light.**
  - The phone kebab shows only "Add panel" and "Refine with AI".
  - Tapping a stack card opens the detail modal, whose header shows provenance, "Ask about this panel" (secondary outline), Edit (the one accent) and Close. A long title wraps cleanly onto its own row.
  - The ask sheet stacks above the modal, with two open dialogs, the sheet last.
  - A real `e` keypress on the sheet's Close button left the modal in view mode.
  - Escape closed only the sheet and focus went back to `.panel-detail-modal__ask-btn`.
  - The button is 28 px tall, with a `::after` hit area of 44 px.
  - Submitting at 390 px sent the panel route for the tapped panel.
- **Design standard.** Only tokens are used (`--control-sm`, `--space-3`, `--app-border-subtle`, `--app-radius-sm`, `--text-xs`, `--weight-medium`, `--app-surface-soft`, `--app-focus-ring`). The change reuses `ActionsMenu` and `BottomSheet` and keeps one accent per surface. `DESIGN.md` and `CLAUDE.md` are updated to match the shipped behaviour.
- **Persisted screenshots:**
  - `/home/matt/Development/helio/.concertino/runs/HEL-2031/evidence/.concertino/scratch/HEL-2031/sk-desktop-light-menu.png`
  - `…/sk-desktop-dark-menu.png`
  - `…/sk-desktop-light-error.png`
  - `…/sk-phone-dark-detail.png`
  - `…/sk-phone-dark-sheet.png`
  - `…/sk-phone-light-sheet.png`

**File length.** No file this PR created or grew is past 400 lines. Over 380: `App.tsx` 389 (was 384) and `PanelDetailModal.tsx` 393 (was 381). DESIGN.md is a doc that was already over and grew by 8 lines.

**Evidence quality.** `red-run.txt` is a hand-written summary (the hook refused a red commit). It is backed by raw outputs:
- `evidence/mutations.txt`: M1 widening the scope fails 4 tests, M2 dropping the dashboard gate fails the refusal-shape test, M3 loosening the E guard fails 1 jest test.
- `evidence/red-stable-opener.txt`: raw output.

So the load-bearing tests are shown failable. The summary-only red is weaker than a raw log, but it is not what this verdict rests on. No mtime-ordering claims are relied on.

### AC trace
1. **The ⋮ item is on every Output panel, and the toolbar has no dashboard ask.** Covered by the `PanelCardHeader.tsx` `askItems`, the removals in `DashboardMetaRow.tsx` and `CommandBar.tsx`, the live screenshots and the hel1773/hel1746 e2e runs.
2. **The ask is grounded on the panel's one Output, and an out-of-scope id gets an error.** `AskPanelScopeSpec` "list only the asked panel's Output and refuse another panel's Output id": `byId("r")._3 == true` with `Output … is not available to this question`. The RLS variant passes in `AskGranteeRlsSpec`.
3. **Grantee and tier rules are unchanged.** `AskPanelScopeSpec` covers:
   - owner, editor and dashboard-only viewer get 200;
   - free tier gets `403 TIER_FORBIDDEN` with 0 hops;
   - beta is charged weight 4 once, retry included;
   - stranger and public-grant callers get the same 404 with 0 hops and no usage.
4. **Fixtures and e2e are updated and pass.** `AskSeamSpec` passes with no fixture diff, and the e2e run passed 29/29 keyless.

### Verdict: CONFIRM

### Non-blocking notes
- The drawer and sheet title "Ask about this panel" does not name the panel. Once the scrim (desktop) or the full sheet (phone) covers the board, "this" has no visible referent. A subtitle with the panel title would help, but neither the design nor the ticket asks for it.
- The two `ExistenceNotLeakedRows` panel rows seed a `text` panel, so they are vacuous for a dropped dashboard gate: M2 passed the leak spec. That case is caught by `AskPanelScopeSpec` instead. A row variant seeded with an Output panel would make the leak table discriminating. The evaluator also suggested this.
- `usePanelAskState.test.tsx` "opens … and closes keeping the panel" asserts only the open (evaluator note, still true).
- Process: my backend `testOnly` invocation piped through `tail`, against C-rule wording. The output was read in full from the task file and is quoted above.
