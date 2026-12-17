## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `257ece11209f104d3813d1ea7d7d2cd1f942f786` against live base `5743ea1848e2ac52683f5492f1da7d14f9f601a8`. Part A scope only.

### Verdict: REFUTE

One blocking defect. A user who changes a chart through the assistant while looking at its dashboard is told "Applied." and keeps
seeing the old chart, also after a page reload. The retired review page showed the new chart, so this branch caused it.

### Change Requests

1. **An applied Output update does not reach the open dashboard, and a reload does not fix it.**

   Steps: open a dashboard with a chart panel, press Ctrl+J, apply a patch set that updates that Output's config (bar to pie, note
   "Old note" to "New note"), close the assistant. The patch set is the kind `propose_patch_set` offers (target `output`, op `update`).

   | Path | Right after "Applied" | Full page reload | Leave the board and return | Second reload |
   |---|---|---|---|---|
   | Ctrl+J over the open board, 3 of 3 runs | old chart | old chart (20 s later) | old chart | old chart |
   | Same, then a pipeline run started through the API | old chart | old chart | not driven | old chart 20 s after the run |
   | Apply from `/chat`, response lost, outcome arrives by the poll, then back to the board (1 run) | old chart | old chart | not driven | not driven |
   | Apply from `/chat` with a normal 200, then back to the board | new chart | new chart | - | - |
   | The old `/patch-sets/review` page, same patch set, same board | new chart | - | - | - |

   The server held the new config (`GET /api/outputs/:id`) in the two runs where I read it back.

   Cause, read in the code:
   - `frontend/src/features/panels/hooks/useOutputMeta.ts` reads an Output's config on mount or when `outputId` changes. Nothing tells a
     mounted panel to read it again. `refreshLoadedDashboardPanels` refetches the panel list only, and the panels stay mounted.
   - `invalidateAll()` in `assistant/services/proposalOutcomeService.ts` runs only for a `recorded` answer. A 409 from another tab and an
     outcome found by the poll skip it, so a panel remounted within the 30 s retention reuses the old config.
   - After a reload the dashboard's warm copy (`dashboards/tabs/warm`, 15 min TTL) restores the old config. That hole is also on main (see
     follow-up 1); here it turns a missed refresh into one the user cannot clear by reloading.

   Required:
   - Every way an outcome becomes `applied` in this tab (200, 409, poll, conversation response) invalidates the held Output data, and the
     panels mounted on the open dashboard read their Output config again. The shared listener is the natural place.
   - After that, a reload must show the new config too. Check that the warm copy is rewritten.
   - Red first, e2e: an Output config update applied with Ctrl+J over the open board, asserting the panel's new content, then a reload.
     Add the lost-response case from `/chat`. My probe can be reused: `sk2-output-over-board.probe.ts`.
   - Add the row to `refresh-matrix.md`: its `output-*` rows were driven on the pipeline page only, never on a dashboard.

   Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-2043/evidence/e2e-evidence/HEL-2043/`:
   `sk2-output-over-board-applied.png`, `sk2-output-over-board-reloaded.png`, `sk2-output-old-route-applied.png`,
   `sk2-output-over-board.probe.ts`.

### Round 1 items

| Item | State |
|---|---|
| 1. Panel edits not shown on the loaded dashboard, Undo included | Fixed for panel edits (full grid green). The same class remains for Output edits: change request 1 |
| 2. Link to "Dashboard not found" after a 409 or a lost response | Fixed. Two tabs clicked at once: both links open the board |
| 3. Failure shown off screen | Fixed. The reason sits directly above the buttons at 390 and 1280 px |

### What I verified (with evidence)

- **e2e, fresh, exit 0:** `HELIO_REFRESH_MATRIX=1`, all hel2043, hel2042 and hel666 specs: 155 passed, 1 skipped (156 tests).
- **Apply exactly once:** double click in two tabs at the same moment, one of them reloaded at once: one request per tab, one dashboard on
  the server, both cards "Applied". The claim is the primary key plus a conditional update (read in the repository).
- **Ownership:** another user gets 404 on apply and reject, a signed-out caller 401.
- **The model never applies:** the apply route is reached only from the card's click; no tool was added.
- **Failure texts:** changed elsewhere ("Nothing was applied: edit 1 (...) changed since this preview. Re-preview..."), target deleted
  ("Didn't apply: edit 1: panel not found", Reject still offered, same after a reload).
- **Open page deleted from under the assistant:** dashboard, pipeline and source pages each switch to their not-found state.
- **Open board, other edits:** layout and background changes show at once; text typed in a form panel survives an apply and an Undo.
- **The card itself:** looked at undecided, applied and failed states across 390 and 1280 px, light and dark. No visual objection.
- **Not re-run:** backend suites, jest, lint and typecheck. I rely on the evaluator's results for these; the verdict does not depend on them.

### Follow-ups (not blocking)

1. **MEDIUM, also on main.** A dashboard reloaded after another client changed an Output's config shows the old config from the warm copy.
   Driven with a plain `PATCH /api/outputs/:id` and a reload, no assistant involved.
2. **MEDIUM, from this branch.** An apply that never reached the server (offline click) reads "Applying…", then "Still applying. This can
   take a while for a pipeline." with only "Check again", which cannot settle because the server has no outcome. Leaving and returning, or a
   reload, brings Apply back. Nothing is lost or applied twice, and the never-re-send rule is a confirmed design choice.
3. **LOW, from this branch.** Undo of a source rename leaves the new source name on the open pipeline page and in the pipelines list until
   the pipeline is reopened or the app reloaded: `refreshListsForEdits` does not re-read pipelines for a `dataSource` edit. I do not
   block on it because the app's own source rename leaves the pipelines list stale in the same way (driven, no assistant).
4. **LOW.** Failure texts can show raw ids ("output 0000...dead not found").

### Why change request 1 blocks and the others do not

It is the ordinary use of the assistant over a dashboard ("make this a pie chart"), the app states success, the screen contradicts it, a
reload does not help, and the page this ticket replaces did it correctly. The others have an obvious way out, or main already behaves so.

### Gate observation

`refresh-matrix.md` proves Output edits on the pipeline page and panel edits on the dashboard. Nobody crossed the two, so a 92-cell green
grid did not cover the surface where an Output is actually seen. The grid should be read as "kind x every screen that shows it".

### Method notes

- The old-route row was driven in this branch through `/patch-sets/review` with the patch set in the route state. That page's accept path
  is the same as on main; I did not start a main build.
- My probe runs were piped through a filter to drop seed lines, against the no-piped-runs rule. The e2e gate run above was not piped.
- The evaluation reports were read only after the defect was found. No claim here rests on file times.

### Cleanup

Servers stopped. Test users deleted by the recorded-id teardown. No code changed; the worktree is clean except this report.
