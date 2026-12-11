## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed HEAD:** `f04d747b37d13859324f3b6bbf0f81bdc3bd7b67`. This is the merge of origin/main (HEL-2028) on top of the cycle-2 commits `68242d8f7` (red) and `4598f12a6` (fix).

**Diff base:** resolved live with `resolve-review-base.sh` to `5e4b57e256849b9204156b3fd07436c38281a552`.

### Phase 1: Spec Review — PASS
Issues: none.

I checked each of the cycle-1 notes (1 to 5) against the code and the running app:

1. **Disclosure range keeps the preview minimum.**
   - Code: `paneSizeRanges.ts` adds `centreColumnMin(gap, paddingY) = EDITOR_MIN + PREVIEW_MIN + gap + padding`. `disclosureOutputRange(bodyHeight, centreMin)` subtracts that plus 2px of borders. `PREVIEW_TITLE_ROW`/`PREVIEW_ROWS_MIN` moved here so the editor range and the disclosure range share one constant.
   - Running app at 900x800: Output range is 120..389, down from 424. With Output End and then editor End, the section is 389, the editor 96 and the **preview 133** (cycle 1 measured 98).
   - Page `scrollHeight` equals `clientHeight` (752).
2. **A handle that unmounts mid-drag releases the store.**
   - Code: `previewing` is now the pane id. `release(id)` is called from the `SpinePaneHandle` unmount cleanup, and `PaneSeparator` treats `lostpointercapture` as a cancel. When a normal `pointerup` happens first, the later `lostpointercapture` finds `drag.current === null` and does nothing.
   - Running app: I started a drag on the column Output handle (painted 282.7px, `data-dragging="true"`). I then resized the window from 1280 to 900 so the handle unmounted mid-drag. The body was repainted from the stored 382.7px, which shows that `refresh()` runs again.
3. **No-op keys store nothing.**
   - Code: `PaneSeparator.onKeyDown` commits only when the clamped size differs from the start by at least 0.5px.
   - Running app at 1280x800: Output ArrowLeft with the Output at its maximum left storage unchanged. With the steps list at max (273 = 273), ArrowRight and End stored no `spineWidth`.
4. **Evidence text.** `red-e2e.txt` now names the `.spine-body__spine` mutation correctly.
5. **Tab order.**
   - Code: `SpineStepsHandle` renders right after the steps `<aside>`. `OutputColumnHandle` renders right before the Output slot, which moved to the new `SpineOutputSlot.tsx`.
   - Running app: `.spine-body` children are in the order steps aside, "Resize steps list", editor/preview section, "Resize output pane", live-output.
   - Handle centres still match the boundaries exactly: 577.27 = spine right edge; 897.27 = Output left edge.

**The merge** brought in nothing in this change's area:
- No file was changed on both sides.
- `git diff 4598f12a6 f04d747b3` over `frontend/src/features/pipelines`, `shared/ui`, `shared/session`, `check-tokens.mjs`, `DESIGN.md` and the hel2033 e2e files shows only `sessionModuleStateAllowlistApp.ts`. That file came from HEL-2028 and is outside this change.

### Phase 2: Code Review — PASS
**Gates**, run fresh in `WORKTREE_PATH` on the merged HEAD (log: `/home/matt/Development/helio/.concertino/scratch/HEL-2033/eval2-gates.txt`):
- `npm run lint`: 0
- `npm run format:check`: 0
- `npm run typecheck`: 0
- `check-tokens`: 0
- `check-schema-drift`: 0 (the merge brought in schema changes)
- `npm --prefix frontend run build`: 0
- `npm test`: root 128 suites / 1309 tests and frontend 1149 suites / 11741 tests, all passed (3 workers, nice 19)

**E2E** on the lane DB (`DATABASE_URL` exported, DEV_PORT 7465, 2 workers): **95 passed, 0 failed, none flaky** (log: `/home/matt/Development/helio/.concertino/scratch/HEL-2033/eval2-e2e.txt`). The run covered:
- the hel2033 specs, including the new range and tab-order cases
- hel1579-pipeline-spine*
- hel1632-live-output*
- hel1685, hel1704, hel1705
- hel1608-spine*
- hel1733-draft-outputs*

**File sizes:**
- `PipelineSpineLayout.tsx` is 386 lines, down from 394.
- `SpineOutputSlot.tsx` is 39 and `SpinePaneHandle.test.tsx` is 72.
- Every touched file is under the split threshold.

**Code-quality checklist:**
- Comments state the hazard or contract.
- No FQNs, dead code or new allowlist entries.
- `SpineOutputSlot` keeps the Output `div` at a stable fragment position, so a layout flip does not remount `LiveOutputColumn`.

**Executor self-reports I checked rather than trusted:**
- **No mutation check on the cycle-2 fixes.** Red-then-green is recorded in `evidence/red-cycle2.txt`. Each new test failed on `5fd89d0ba` for the exact defect: 2 commits instead of 0, a preview at 300 instead of 240, a stuck `"180px"`/`"999px"`, the preview at 98, and the handles last in the DOM. Each now passes. That shows the tests can tell the defect from the fix. I could not run mutations myself because the evaluator never modifies code. I accept this.
- **Key-at-limit is covered by jest only.** The jest case fails on the old code, and my running-app probe above confirms the behaviour. No e2e is needed.
- **`sed -i` in `SpinePaneHandle.test.tsx`.** This is the second command-shape slip. The resulting file is formatted and lint-clean, so it is a process note, not a code finding.
- **`--no-verify` on red commit `68242d8f7`.** It is called out in `tasks.md` §4, and the fix commit passes the full hook.

### Phase 3: UI Review — PASS
I checked the running app on 7465 (health 200, `assert-phase.sh servers` PASS) in the shared MCP browser at 1280x800 and 900x800.

- No layout regression: screenshot `/home/matt/Development/helio/.concertino/scratch/HEL-2033/eval2-1280-dark.png`, light theme, not load-bearing.
- The only console error on 7465 is the existing 404 on `/schedule`.
- One `[ECharts] instance disposed` warning appeared on the column-to-disclosure flip. It comes from `LiveOutputColumn` switching layout, not from the slot extraction: the scroller `div` keeps its fragment index.
- The cycle-1 phone, theme and drag checks are covered by the 95 e2e tests above.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- **Classic-scrollbar overlap** of the steps handle is still unverified here: this headless Chromium draws overlay scrollbars. This was carried over from cycle 1.
- **Output headroom** at 1280x800 with default panes is +43px. This was carried over for the skeptic's design judgment.

**Evaluator residue:** user `c27d078f-73f9-4cdc-b4e8-fd03b0243247` and pipeline `8609adfb-16fb-4f3a-a612-fdaf47b3bfd8` were deleted by exact id on helio_hel2033 with the repo's `buildUserDeleteSql`. A post-delete count returned 0. I also cleared stale `helio.pipelinePaneSizes.*` keys and `helio-theme` from the shared browser's localStorage for 7465. The browser is now on `about:blank`. The dev servers on 7465/10372 are still running.
