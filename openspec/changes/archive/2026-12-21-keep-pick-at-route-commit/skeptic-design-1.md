## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at b0e998b594f6868d9edc98e5ec956bab6333ff71 (planning artifacts untracked on top of it).

### What I verified (with evidence)

- **CI trace.** I read it with `readtrace.py`. The Enter key on Filed board was pressed at 1015.114 s.
  `dashboard-changes?ids=67c3...` (Filed) went out at 1015.250 s and `ids=47e6...` (Spare) at 1015.288 s. Every snapshot
  URL after the redirect is Spare. The pick was made and then undone, as design.md says.
- **No other writer explains it.** I listed every `setSelectedDashboardId(` site in `frontend/src`. Hydration had already
  finished: the preferences had no saved tabs, and its own signal request went out at 1014.472 s. There was no popstate.
  That leaves only the `DashboardRoute` effect able to write Spare back. This is by elimination. The trace has no direct
  mark of the effect.
- **The mechanism reproduces.** I wrote my own probe: real `BrowserRouter`, real store and tab listeners, no act
  environment, and a pick from a `MutationObserver` at the commit of the routed id. It covers bare load and quick second
  pick, times list, chip, palette and tab.
  - Today's code: list and tab lose the pick in both modes (`A > pick > C > A`; `A > B > pick > C > B`), 4 of 8 red. Chip
    and palette bounce `C > A > C` and recover.
  - `useLayoutEffect` in a copy of the component: 8 of 8 end on C with no bounce. Exactly one entry is added per pick, and
    one Back returns to A or B as the spec delta says.
- **The other window.** I swept picks 0-400 ms (10 ms steps) during a slow, interruptible route render, for bare and second
  pick, each with and without an immediate Back. That is 164 picks per variant. Today's code and the fixed copy both end
  correctly every time, so the layout effect adds no regression there. The design only claimed this for today's code.
- **Before HEL-2185** bare `/dashboards` rendered `<PanelList />`, not `DashboardRoute` (572f9d54a diff of `AppRoutes.tsx`).
  Three distinct CI runs have the `:131` failure in `ci-history.txt`, all after that commit.
- **Pickers.** The breadcrumb picker and title sheet share `usePickerSelection.ts:114`, which only dispatches, so the list
  case covers their shape. The tab strip goes through `activateTab` and the real listener. All six are accounted for.
- **Artifacts.** No placeholders or contradictions. The ticket's ACs map to tasks 1.1-1.3, 2.1-2.2 and 3.1-3.3.
  `openspec validate --strict` passes. No API, schema or migration is touched.
- **Not re-run:** the design's "129 suites, 1163 tests pass" and the 160-pick sweep count. Task 3.3 must run the full suite.

Probe sources: `.concertino/runs/HEL-2206/evidence/skeptic-design-1/` in the main checkout (sources only; the results are
the ones stated above). I removed them from the worktree.

### Verdict: CONFIRM

### Non-blocking notes

1. **Bare-load case recipe.** RTL's `render` runs inside `act`. With `mountRoutes({ path: "/dashboards", selected: "A" })`
   the redirect, its commit and the effect all finish before an observer can be armed, so the pick never fires. What works:
   mount with `selected: null`, arm the observer, then dispatch the selection of A outside `act`. Keep D3's "the pick really
   fired" assertion, because it catches this.
2. **Red commit (task 1.2).** The pre-commit hook runs jest and will refuse a red test. Driver rule C12 applies: keep the
   raw run as .txt and say so in the PR.
3. **Spec wording.** "whatever the page was still doing when the pick arrived" promises more than this change proves.
   Consider limiting it to the window right after the URL change, which the next sentence and both scenarios describe.
4. **The new effect comment** should say that a passive effect can run after a later pick. "Runs earlier" is not enough to
   stop someone changing it back.
5. **e2e list (task 3.2)** should include the hel2185 specs, `hel2043-open-page`, the first-run landing, the tab strip,
   the palette and hel2079, found by body and helpers.
