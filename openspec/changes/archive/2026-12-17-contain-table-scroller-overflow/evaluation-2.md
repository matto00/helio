## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed HEAD:** 92f210e5d2709c175b41126f176e4dfa89883946
- Cycle-2 commits: 4b53dca57 (red) and 92f210e5d (fix), both made with `-n` for CON-313.
- Diff base: bc6eafd4b13225a70dfd20440a708b441165914f, from resolve-review-base.sh.

Evaluator evidence lives in `/home/matt/Development/helio/.concertino/runs/HEL-1026/evidence/.concertino/scratch/HEL-1026/`. In this report it is called `<ev>/`.

### Phase 1: Spec Review — PASS

**CR1 (evaluation-1): resolved.**
- `FieldDeclarationTable.tsx` now wraps the `<table>` in `.field-declaration-table__scroll`. The rule (FieldDeclarationTable.css) sets `position: relative; overflow-x: auto; min-width: 0`.
- The selector is in TABLE_SCROLLERS, so the CSS guard covers it.
- I re-measured the source detail schema editor at 390 and 1280, light and dark:
  - `main` sw == cw at both widths (390/390 and 976/976).
  - At 390 the table (365 px) scrolls inside the wrapper (cw 300).
  - Evidence: `<ev>/eval2-ui-out.txt`.
- The executor's before and after U| rows (`measurements-unscrolled-tables.txt`, `after-cycle2.txt`) agree with my cycle-1 probe: 401 and 410 before, flush after, at 375/390/430.

**CR2: resolved.**
- design.md replaces the "not a table" bullet with a cycle-2 correction naming the real cause.
- measurements-other-scrollers.txt keeps its R rows and adds a labelled CORRECTION above the retracted paragraph.

**Spec fit.** The new `tableRenderSites.ts` / `.test.ts` closes the gap I named in cycle 1: a table with no scroller is invisible to a CSS-only guard. Every non-test `.tsx` with a JSX `<table` must name its scroller.
- I checked the site list: 16 files, matching the `<table` render sites in `frontend/src`.
- AgentMemoryList is listed as `none`, with a measurement reason (flush with a 300-character unbroken word at 375/390/430). That is a measured exemption, not a hand-wave.

**C1 (CONSTRAINTS):** honoured. The new scroller was found, measured, contained and classified (18 table scrollers, 36 non-table).

### Phase 2: Code Review — PASS

**Gates, run fresh in WORKTREE_PATH at 92f210e5d:**

| Gate | Result |
|---|---|
| `npm run lint` | Exit 1. All 24 errors are in gitignored `scripts/concertino/**/*.cjs` (CON-313); 0 errors elsewhere. |
| `eslint --max-warnings=0` on every changed `frontend/**/*.ts(x)` | Exit 0 |
| `npm run typecheck` | Exit 0 |
| `npm run format:check` | Exit 0 |
| `npm test` (lane DATABASE_URL, 3 workers) | Exit 0. Root: 134 suites / 1382 tests. Frontend: 1313 suites / 13300 tests. |
| `npm --prefix frontend run build` | Exit 0 |
| All 32 other `.husky/pre-commit` steps | Each exits 0 |
| e2e: all six `hel1774-modal-scroll-*` specs + `hel2010-source-warning-spacing` (one batch, 2 workers, lane DB, DEV_PORT 6458) | 40 passed, 4 skipped (`<ev>/eval2-e2e.txt`) |

- The 4 skips are the suite's own skips for dashboard-dialogs at 375 and 390; they are not failures.
- hel2010 (source detail surface) is green, including :145.
- `-n` commits: both are disclosed in their messages. With the other hook steps green on this diff, the skip is justified.

**Red-first check.**
- I re-ran both guards at the red commit 4b53dca57 in a detached scratch worktree (since removed).
- Result: 3 failed, 17 passed, with the same three failures and the same named entries as `red-cycle2-guards.txt` (`<ev>/eval2-red-repro.txt`, full runner output).
- The red commit holds only the guards and evidence; it makes no FieldDeclarationTable change.

**Static-override hole (my cycle-1 mutation G): closed.**
- `discoverScrollers` now marks a selector uncontained if any rule for it resets `position` to static, initial, unset or revert.
- A parser self-test covers all four values, and the executor's real-CSS mutation turned the guard red.

**Code quality.**
- Files are small: FieldDeclarationTable.tsx 239, tableRenderSites.ts 87, tableRenderSites.test.ts 84, cssOverflowScrollers.ts 151 lines. No file this PR creates or grows is over ~400 lines.
- No `any`. Tokens are unchanged: the new rule has no spacing or colour values.
- The FieldDeclarationTable.tsx diff is indentation plus the wrapper `div` only. `git diff -w` shows two added lines.
- Absolute or popover descendants are safe. The Field type `Select` panel is portaled and `position: fixed` (Select.tsx:197, inputs.css:117), so the new scroller cannot clip it. I confirmed the option menu opens fully visible in the dialog at 390 and 1280, both themes.

### Phase 3: UI Review — PASS

I used my own headless Chromium against the lane dev server on 6458 (StrictMode on), not the shared MCP browser. The throwaway user was removed by exact id.

**Add-source dialog, Manual, field-declaration step.** The executor said this dialog does not render FieldDeclarationTable. That is wrong: `AddSourceModal.tsx:171` renders `StaticSourceForm`, which renders `<FieldDeclarationTable>` at `StaticSourceForm.tsx:167`. So I checked it at 390 and 1280, light and dark:
- **Phone (390):** `.ui-modal__body` no longer scrolls sideways (sw 350 == cw 350). The 356 px table now pans inside its own wrapper (cw 310).
- **Desktop (1280):** the wrapper is flush (498/498), with no visual change.
- **Focus:** the focused field input's accent border is fully visible (4 px of room at left, 31-37 px at top). The type menu opens unclipped.
- **Console:** no errors.
- **Screenshots:** in `<ev>/../eval2-shots`, i.e. `/home/matt/Development/helio/.concertino/scratch/HEL-1026/eval2-shots/`. The measured numbers in `eval2-ui-out.txt` are the load-bearing evidence.

**Source detail schema editor:** flush at 390 and 1280 in both themes (see Phase 1).

**List pages:** unchanged since cycle 1, which already measured them flush at 375-1440 in both themes. The cycle-2 diff does not touch them.

### Overall: PASS

### Non-blocking Suggestions

- **Fix the false claim in after-cycle2.txt.** Item 4 says "The add-source dialog does not render FieldDeclarationTable ... so the dialog is unchanged." That is false (see Phase 3). Correct it in the delivery pass so the archived evidence does not mislead: the dialog is changed, and the change improves it, because the table now scrolls in its own wrapper instead of the modal body.
- **Red evidence is trimmed.** `red-cycle2-guards.txt` trims the code frames (it says so), and the brief asks for verbatim raw red output. The failure names, the diffs and the summary are intact, and my full reproduction at 4b53dca57 matches (`<ev>/eval2-red-repro.txt`). It is not blocking, but this is the second labelled excerpt in this lane.
- **Inventory order.** `tableScrollerInventory.ts` inserts `features/sources/...FieldDeclarationTable.css` between the `features/panels/...` entries, so the list is no longer alphabetical. Cosmetic.
- **Keyboard reach.** The new scroller has no `tabIndex` or accessible name, unlike the list scrollers. Its content is focusable inputs, so keyboard users already reach and scroll it by tabbing. Optional.
