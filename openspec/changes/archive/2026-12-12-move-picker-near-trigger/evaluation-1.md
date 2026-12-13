## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ecaba4fd8db70501c72bd6f999d3dddc13fe2080` against base `66f1049f2` (resolved live, `resolve-review-base.sh`).
Gates, e2e and the running-app check were all re-run by the evaluator on the lane DB `helio_hel2097` (dev 7529, backend
10436), not taken from the executor's report.

### Phase 1: Spec Review — FAIL

- AC "opens next to its trigger, or as a sheet that names the item, on every surface that uses the shared picker": met.
  At the phone shell width `MovePicker` renders a `BottomSheet fit` titled "Move <item> to". D0 holds: only the three
  overview tables can open the picker at 390 px. This is re-proven in the running app by the sheet spec's D0 test,
  which I re-ran green.
- AC "desktop placement unchanged": met. `hel2097-move-picker-desktop` compares the picker box against its row with the
  red-run baseline on all six surfaces in both themes, and I re-ran it green. `hel2078-desktop-unchanged` is green. In
  the live 1280 px check (connectors table, dark), the in-place chip row matched HEL-2078.
- AC "red first in the running app, both themes, 390 and 1280": met for the sheet (red-run.txt, 390 px light and dark)
  and for desktop (the 1280 px baseline). C15 is met: green-run.txt M1 records the e2e `toBeFocused` failure under the
  layout-effect-only mutation, and the spec is unchanged since the red commit apart from an added `atRest` wait.
- Owner item 1 (hit areas): met. A `::after` expander plus a tiling gap replaces the painted boxes. The bisection gives
  44/44 on both axes on all three tables, and mutations M3 and M4 are recorded.
- Owner item 3 (no-folder geometry): met, with mutations recorded for sources, pipelines and connectors.
- **Owner item 2 / design D6 (deep-link count): the assertion is added, but its required red proof is missing.** D6 says
  "red-proof by a mutation that issues a second list fetch (or by asserting the old code path) and record it".
  green-run.txt states the mutation "was NOT run". tasks.md 3.1 is nonetheless checked `[x]` with "mutations for ... D6
  ... recorded". This is a task marked done that does not match the work.
- HEL-2079 focus behaviour: kept. `hel2079-move-focus-lists` and `hel2079-move-focus-tables` are green. The sheet spec
  covers the expanded-folder pick, the collapsed-folder pick, the failed move, and all six close paths under Full plus
  two under Off.
- Deviation 4, the existing-test edits, is legitimate. `hel1574-shell-rail-rail-and-list:200`,
  `hel2079-move-focus-lists:54-57` and `DashboardList.folders.test.tsx:205/220/240` now find the dashboards group by the
  new item-naming name. They assert the D4 behaviour more specifically, and no assertion is removed.
- Deviation 1, the jest red refused by the hook, is consistent with C12. Commit `198f7e1e6` holds no jest file, and
  red-run.txt records the TS2322 red.
- DESIGN.md §10 is updated (D6a), and the spec delta is present. There is no scope creep and no backend or schema change.

### Phase 2: Code Review — PASS

I re-ran the gates fresh after `npm ci`, root and frontend:
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run typecheck`: exit 0
- `npm test`: 133 + 1190 suites, 1373 + 12100 tests, all pass
- `npm --prefix frontend run build`: exit 0

This covers deviation 5: the executor did not re-run the gates after its last commit, and they are green at HEAD.

E2E, re-run with 2 workers, all green:
- 46/46: the three hel2097 specs, `hel2078-deeplink-pipelines-list`, `hel2078-overview-widths` and
  `hel2078-move-picker-pinned`
- 121/121: `hel2079-*`, `hel2078-desktop-unchanged`, `hel2078-folder-header-pinned`, `hel2078-phone-sheet-folders`,
  `hel1605-row-delete-confirm`, `hel2035-*`, `hel1574-shell-rail-rail-and-list`, and
  `hel1582-...-sheet-motion-and-probes` (a `BottomSheet` regression check)

File length: no created or grown code file is near 400 lines. The largest are `MovePicker.tsx` (172),
`hel2097-move-picker-sheet.spec.ts` (231) and `hel2078-overview-widths.spec.ts` (201). DESIGN.md is a pre-existing
2198-line document that grew by 10.

Code findings:
- `BottomSheet` `fit` and `closeRef` are additive and default off. `closeRef` is cleared on unmount. Other consumers are
  unchanged, and the sheet-motion e2e is green.
- `MovePicker`: the first outcome wins (`record`), and the scope is captured before the close. The passive effect keyed
  on `sheetOpen` runs the HEL-2079 chains after `Modal` closes; M2 proves this ordering under Full. The
  `eslint-disable` for exhaustive-deps is justified inline.
- CSS uses tokens only. Every compact rule carries `:not(.move-picker__group--sheet)`, and a jest guard checks every
  selector in the gate block.
- Deviation 3 (process): the `cat >>` heredoc append and the overwrite-then-restore of `FolderedTableBodies.css.test.ts`
  were command-shape breaches. Their end state is correct: the overview-widths addition reads cleanly, and the CSS test
  file is coherent. I note the breach and do not count it against the code.

### Phase 3: UI Review — PASS

- The 390 px screenshots from my run (`e2e-evidence/HEL-2097/after-sheet-{sources,pipelines,connectors}-{light,dark}-390.png`)
  show:
  - a content-height sheet anchored to the bottom, with a grab handle and a title naming the item;
  - a long title that wraps;
  - full-width 44 px rows, with the disabled current location faded;
  - the same surface, radius and border language as the existing phone sheets in both themes.
- Live check in the shared MCP browser (port 7529, no stray dialog, throwaway user deleted afterwards by exact id):
  - At 1280 px dark, the connectors in-place picker is unchanged.
  - Resizing to 390 px with the picker open switches it to the sheet "Move Github conn to" with no console errors.
  - Escape then closes the sheet and focus lands on "Github conn actions".
- Accessibility: the dialog is named for the item, the group keeps its item-naming `aria-label`, and keyboard Escape,
  Cancel and the X button are all covered.

### Overall: FAIL

### Change Requests

1. **Prove D6 red and record it (owner item 2; design D6; tasks.md 3.1).** Apply a temporary app mutation that issues
   a second `GET /api/pipelines` on the cold deep link. For example, in `frontend/src/features/pipelines/services/pipelineService.ts`
   (the `httpClient.get("/api/pipelines", ...)` list fetch near line 38), issue the request twice. Alternatively,
   dispatch the list thunk a second time from the pipelines shell.
   - Run `e2e/hel2078-deeplink-pipelines-list.spec.ts` at 390 and 1280.
   - Record in green-run.txt that `expect(listRequests).toHaveLength(1)` fails, with the received length, then revert
     the mutation and confirm with `git diff`.
   - If no mutation can be found, untick 3.1's D6 part and state why, rather than leaving it checked.

### Non-blocking Suggestions

- `frontend/src/features/folders/ui/FolderedTableBodies.css.test.ts:232-235`: `/width:\s*44px\s*;/` also matches
  `min-width: 44px;`, so this test no longer tells the expander apart from the painted box it replaced. The new
  `FolderedTablePicker.css.test.ts` covers this, but anchoring the regex (`/(^|[\s;{])width:\s*44px/`) or pointing the
  test at the expander rule body would keep this file meaningful.
- When the viewport crosses 768 px while the picker is open (D2 says no test is required), focus lands on the sheet
  title, not the first option, because the `[phone]` effect re-runs before the switched-in `Modal` has finished
  focusing. This is harmless, but worth a line in design.md as a known edge.
- Visual judgment for the skeptic: in the sheet, Cancel has the same bordered row treatment as the destination options,
  with muted text only.
