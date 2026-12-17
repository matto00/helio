## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `6e66bac3cfe35b707963d772f320edd0514584d5`; origin/main (`3db06dcd6`) is an ancestor. Part A scope only.

### What I verified (with evidence)

Evidence directory for screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2043/evidence/e2e-evidence/HEL-2043/`

- **Server exactly-once: holds.** Read the service, repository, routes, links mapping and V159. The claim is an insert or a conditional update on the primary key; finalize and reject are conditional on status; anything after the first write is terminal. Ran `*AssistantProposal* *AssistantPatch* *RlsPolicyGuardSpec *V119OwnerFk*`: 17 suites, 265 tests, 0 failed.
- **The model never applies: holds.** No tool was added; the apply route is the only path, reached by a click.
- **Gates re-run:** lint, typecheck, format, schemas, openspec, scala-quality and tokens all exit 0. Frontend jest for the touched areas: 204 suites, 1729 tests green. No touched source file is over 400 lines (largest 399).
- **e2e hel2043 + hel2042:** 43 of 44 passed. The one failure (hel2042 combined, 390px dark, `Review proposal` never appeared within 120 s) did not reproduce in 12/12 combined repeats or 64/64 repeats of the whole file. Treated as unstable, not as a finding.
- **Production `/proposals/review`:** the route and its section entry exist only under `IS_DEV` (`import.meta.env.DEV`). A production visit falls to the `*` route: "Page not found / That page doesn't exist or may have moved. / Back to dashboards" (`skeptic-notfound.png`, rendered in dev at an unknown path). Acceptable. I did not serve a production build.
- **Visual:** undecided, applied and failed cards looked at in a mix of widths and themes. Tokens, shared buttons and theme parity are fine. 44px touch expanders are present on a coarse pointer.
- **Driven by hand in the running app** (Playwright scripts, real backend, client-side navigation, no reload). This is where it fails; see the change requests.

| Scenario | Server | What the user sees after the outcome's link |
| --- | --- | --- |
| View board, apply a panel rename | `Renamed sk-panel`, `Total` | old title `Orders`; still old 24 s later |
| View board, apply panel delete + create | `Brand new`, `Total` | `Orders`, `Total`: the deleted panel is shown, the new one is missing |
| View board, apply a dashboard rename | renamed | renamed (correct) |
| Undo of the dashboard rename | restored | restored (correct) |
| Undo of the panel rename | restored | no panel refetch; the view matches only because it never changed |
| Dashboard proposal applied in another tab, then Apply here (409 applied) | dashboard exists | "Dashboard not found" |
| Dashboard proposal whose apply response is lost, settled by the poll | dashboard exists | "Dashboard not found" |

### Verdict: REFUTE

### Change Requests

1. **A panel edit applied from the card is not shown on the dashboard already loaded in the app.**
   `frontend/src/features/assistant/ui/proposalCard/useOnApplied.ts:28-39` dispatches `markDashboardPanelsStale(id)` and never `fetchPanels(id)`. `useAppShellLifecycle` reloads panels only when `selectedDashboardId` changes, so following the link back to the selected dashboard refetches nothing. The request log after Apply and after the link holds no `GET /api/dashboards/:id/panels`. `patchSetsSlice.ts` (`invalidateAffectedState`) documents this exact trap and does mark-stale then fetch; the new path dropped it, so this is a regression from the retired page.
   - Fix: read `loadedDashboardId` BEFORE marking stale; when it is the touched dashboard, mark stale and fetch its panels. Do not fetch a dashboard that is not loaded (that would overwrite the visible grid).
   - Undo: marking stale sets `loadedDashboardId` to null, so `undoPatchSet`'s own guard then skips its refetch. Undo must also show the restored panels, both when clicked on the dashboard and when clicked in the conversation before following the link.
   - Tests, red first: e2e that opens the dashboard, goes to the conversation by in-app navigation, applies, follows the link and asserts the new panel title, then clicks Undo and asserts the old one. Cover a panel create or delete at least in jest. The current e2e asserts only the link's `href` and never follows it.
   - Evidence: `skeptic-panel-3-after-link.png`, `skeptic-del-after-link.png`.

2. **The link leads to "Dashboard not found" when the applied outcome arrives any way other than this tab's own 200.**
   `useProposalActions.ts` calls `onApplied` only for `recorded`. The `decided` branch (409 from a second tab) and `useApplyingPoll.ts` (lost response, 503/504, timeout) only record the outcome, so the created dashboard never enters the store. These are the two-tab and slow-apply cases the ticket names, and they break "After applying, the conversation links to the dashboard that changed". The same gap leaves stale panels for patch sets.
   - Fix: run the store refresh whenever an outcome becomes `applied` in this tab from a 200, a 409 or the poll. Keep the Undo toast limited to an apply made by this tab's click, never on reload. Outcomes already applied when the conversation loads must also link correctly if the store's list predates them.
   - Tests, red first: second tab (409 applied) and lost response then poll, each following the link to a rendered dashboard.
   - Evidence: `skeptic-b-second-tab.png`, `skeptic-b-lost-response.png`.

3. **A failed apply shows nothing where the user clicked.**
   `ProposalFrame.tsx` renders the recorded failure and the request error above the body, while the buttons sit below it and the log stays pinned to the bottom. With a two-panel proposal, 2 s after clicking Apply the alert is off screen: at 390x844 its box is top -137 / bottom -67, at 1280x800 top -25 / bottom 9 (under the header). The user sees the button re-enable and no reason. Longer proposals are worse.
   - Fix: show the failure and the request error next to the actions (or bring them into view), inline and in the full-size dialog. Check the stale "changed since this preview" banner the same way.
   - Test: e2e asserting the alert is in the viewport after a failed apply at both widths (`toBeInViewport`), with a proposal tall enough to scroll.
   - Evidence: `skeptic-failed-390.png`, `skeptic-failed-1280.png`.

### Non-blocking notes

- `ProposalCard.css` wraps the actions at 390px with an 8px row gap. With 32px buttons and 44px expanders the touch areas of the two rows overlap by 4px; DESIGN.md's tiling rule wants 12px there under the touch gate.
- A recorded patch failure reads "Didn't apply: edit 0: panel not found", then the same text again from the preview error. It repeats itself and uses a zero-based index.
- If a link-name lookup throws after a patch set applied, the outcome is stored as a terminal failure "may have partly applied" and loses its links. Safe direction, but it misreports a success.
- D3 and the design still promise `assistant-proposal-apply-request.schema.json`; tasks 3.6 records why it was not added. Align the design text.
- `extractProposal` has no production caller.

### Gate observation

The evaluator's PASS and the e2e suite checked the outcome link's `href` but never followed it, so CR1 and CR2 went unseen.

### Cleanup

Servers stopped (both ports closed). All my throwaway users were deleted by the e2e teardown. Still in lane DB `helio_hel2043`: the earlier skeptic's user `b39896ae-1cea-4f5c-b7c6-995daf9fa5a7` and its one dashboard. I did not create it and left it.
