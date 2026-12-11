## Evaluation Report — Cycle 4 (evaluation-4.md)

Final-gate extension round. Scope: skeptic-final-2.md CR1 and CR2.

- **Reviewed HEAD:** `a61cb7d041c0a96f0121ad5d0a1d24e462c71894`.
- **Diff base:** resolved live with `resolve-review-base.sh` to `595f6804e064a347b4f156887bf319a86d96b84d` (origin/main).
- **Commits reviewed since c5f138e5d:**
  - `66b2b7c0f` (red-first e2e)
  - `4de3c86ab` (fix)
  - `205cd610a` (merge of origin/main 595f6804e)
  - `a61cb7d04` (End goes to the real range maximum)
- **Report file name.** The orchestrator named this file `evaluation-4.md` (to match cycle 4). `next-report-number.sh` returned `evaluation-3.md`. No `evaluation-3.md` or `evaluation-4.md` existed, so there is no collision.
- **Gate chain gap.** There is no cycle-3 evaluator report: c5f138e5d reached the final gate without one.

Evidence log (all numbers below come from it): `/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/.concertino/scratch/HEL-2033/ev4-results.txt`. The probe scripts are persisted next to it (`ev4-probe*.cjs`, `ev4-cleanup.cjs`).

### Phase 1: Spec Review — FAIL

- **CR1 (centre column squeezed after a window shrink): closed.**
  - Repro: steps list stored at 480 at 1600, then shrink to 1280.
  - Result: steps 316, centre 320, Output 340. The Output handle reads `340/280/340` and matches its painted width. At c5f138e5d the centre column was 260.
  - -60/+60 on the steps list gives 256 then 316. Back at 1600 the centre is 617. At 1024 the layout switches to disclosure.
  - Identical in light and dark.
- **CR2 (unsized editor above its range at 900x700): partly closed.**
  - Fixed: a downward drag (6px or 40px) and ArrowDown no longer move the editor. `aria-valuenow` equals the painted height (`281/96/281`).
  - Not fixed: the shrinking direction now goes outside the range and then snaps. See Change Request 1.
- **Planning artifacts do not match the behaviour.**
  - design.md D3 and the comment at `PaneSizeStore.ts:148` both say: "a commit may return the pane down to, never past, its painted size".
  - In the running app no such state survives. The commit stores a value above the range (for example `{editorHeight:265}`), then `settle` (`PaneSizeStore.ts:192`) clamps the applied size to the range maximum (185).
- **Spec requirement broken:** "Dragging a handle SHALL resize its pane, following the pointer, within the pane's range … No drag, key press or stored value SHALL size a pane outside its range."
- **Scope, regressions and constraints.** No scope creep in the cycle-4 commits. No regressions found (63-test e2e set green). `CONSTRAINTS` is empty.
- **Fix-in-PR.** No file this PR creates or grows is over about 400 lines. The largest are `PipelineSpineLayout.tsx` at 386, `PaneSizeStore.ts` at 261, and the e2e handles spec at 243.

### Phase 2: Code Review — FAIL

All gates were run fresh on a61cb7d04:

| Gate | Result |
| --- | --- |
| `npm run lint` | 0 |
| `npm run format:check` | 0 |
| `npm run check:tokens` | OK |
| `npm run typecheck` | 0 |
| `npm --prefix frontend run build` | 0 |
| `npm test` (3 workers), root | 128 suites / 1309 tests passed |
| `npm test` (3 workers), frontend | 1151 suites / 11768 tests passed |

format:check and check:tokens are therefore fresh on the tip, which the executor's own runs were not (theirs predated a61cb7d04).

**The red-first record is genuine (verified independently):**
- I created a throwaway worktree detached at 66b2b7c0f: c5f138e5d's code plus the two new tests.
- It ran on its own servers, 7466/10372→10373, against helio_hel2033. The backend code is identical: `git diff c5f138e5d 595f6804e -- backend` is empty.
- The handles spec is unchanged from 66b2b7c0f to HEAD.
- Result: **2 failed, 10 passed**.
  - :169 failed at :180 (centre column below 319.5).
  - :190 failed at :200 (Received 96).
- Afterwards the servers were stopped with `stop-servers.sh` and the worktree removed.

**Code issues:**
- `PaneSizeStore.ts:147-152` `commit` uses `clampSize(px, min, Math.max(max, applied))`. This stores a size that `settle` (:192) never applies, which causes the release snap and the 96px key move in CR 1.
- **The CR2 e2e can pass while the feature is broken.** `e2e/hel2033-pipeline-resizable-panes-handles.spec.ts:190-205` only tests a downward drag. A handle that ignored every drag would still pass it. It needs a shrinking-direction assertion (CR 1).
- **Non-blocking:** `endValue` (`PaneSeparator.tsx:17-19, 97`) has no unit test in `PaneSeparator.test.tsx`. Only the e2e "Output section at its maximum" covers it.

### Phase 3: UI Review — FAIL

Method: headless Chromium against DEV_PORT 7465 (I confirmed it was my lane's port), real mouse and keys, a seeded pipeline with 31 steps, a 14-condition filter, a chart and a table.

- **1280x800, light and dark.**
  - Defaults: steps `273/180/316`, Output `340/280/383`, editor `284/96/486`.
  - Editor drags of +30 and -60 follow the pointer.
  - Output -80 stops at 383 with the centre column at 320. Steps +40 at its maximum does not move.
  - Outer scroll is 752/752.
- **1024x800.**
  - Unsized editor `290/96/290`.
  - A 30px upward drag lands at 260 and stays there (inside the range).
  - The CR1 shrink path at 1024 is fine.
- **900x700, light and dark.**
  - Outer scroll is 652/652 on `.pipeline-detail-page`, `#app-main-content` and `.app-body`.
  - Downward drag and ArrowDown are no-ops.
  - The shrinking direction is broken (CR 1).
- **390x844, light and dark:** 0 separators, 0 horizontal overflow.
- **Console:** 4 "Failed to load resource: 404" resource errors, the same class skeptic-final-2 attributed to `/schedule`. No page errors.
- **Wider e2e run on the tip** (lane DB, 2 workers): all 63 passed, none flaky.
  - The 3 hel2033 specs.
  - hel1685-draft-polish and hel1704-narrow-preview-title.
  - hel1579 (both specs) and hel1608-compact-row-and-mode.
  - hel1684-draft-structural-desktop and hel1705-live-output-refresh.

### Overall: FAIL

### Change Requests

**1. 900x700: after a shrinking drag or key on the unsized editor, the size on screen is not the size you end with (`PaneSizeStore.ts:145-155`, `PaneSeparator.tsx:84-106,122-133`).**

Measured at 900x700 with the Output open and nothing stored (`ev4-probe3.cjs 900 700`):

| Action | Editor height | Handle (now/min/max) | Notes |
| --- | --- | --- | --- |
| Start | 281 | `281/96/281` | |
| 30px upward drag, before release | 251 | `251/96/281` | 66px above the range maximum of 185; the preview is squeezed to about 67px, below its 133px minimum |
| After release | 185 | `185/96/185` | jumps a further 66px past where the pointer was released |
| ArrowUp, one 16px step | 185 | `185/96/185` | a 96px move; stores `{editorHeight:265}`, a size that is never applied |

**Required:**
- What a drag paints must be exactly what is committed on release: no jump after release.
- No drag frame or key press may size the pane outside `[min, rangeMax]`. The only exception is the untouched unsized default.
- One way to do it: when the start size is above the range maximum, a shrinking move goes to `min(size, rangeMax)`. In practice the pane snaps to the range maximum on the first shrinking pixel or key, which is in the pointer's direction, and then follows. Growth stays capped at the start size, as now.
- `commit` must store `clampSize(px, min, max)`.
- Update design.md D3, DESIGN.md (the editor entry around :1102-1106) and the `commit` comment so they describe what actually happens.
- Extend the 900x700 e2e at `handles.spec.ts:190`. After a 30px upward drag:
  - the editor height before release and after release must match within 1px;
  - both must be ≤ the handle's `aria-valuemax`.

  Also assert that ArrowUp moves the editor to at most the range maximum and stores that same value.

**2. Outside the extension's scope; pre-existing since cycle 1, not introduced in cycle 4. A double-click reset leaves the next drag on that handle dead (`PaneSeparator.tsx:108-120`, `PaneSeparator.css`).**
- **What happens.** After a double-click, `getSelection()` is a `Range` anchored in the `.pane-separator`. The next press-and-drag on the handle fires:
  - `pointerdown`, `gotpointercapture` and two `pointermove`s (aria-valuenow reaches 278);
  - then `pointercancel` (the browser starts a native drag of the selection);
  - the size reverts and nothing is stored.
- **Where.** It reproduces 300ms and 1500ms after the double-click, at 900x700 and at 1280x800 with the editor inside its range.
- **Why the gates missed it.** Every e2e drag runs on a freshly loaded page.
- **Required.**
  - Stop text selection on the handle: `user-select: none` on `.pane-separator` and/or `event.preventDefault()` in `onPointerDown` for mouse buttons.
  - Add an e2e that double-clicks a handle and then drags it, and asserts the size changes.
- **If the extension's scope rule takes precedence,** the driver may route this one as a same-PR fix after this gate. It must not be dropped.

### Non-blocking Suggestions

- Add a `PaneSeparator.test.tsx` case for `endValue`: End goes to `endValue` while `max` is wider.
- `rebased()` skips unsized panes (`stored === undefined`). That is correct, but nothing tests it with an unsized pane now painted outside its range. A jest case in `PaneSizeStore.rebase.test.ts` would pin it.

### Critical Path (final-gate extension round)

1. **CR 1 is the remaining in-scope defect.**
   - The fix is small: one clamp in `PaneSeparator`'s shrinking path, the clamp in `commit`, and three doc sentences.
   - Prove it red-first with the extended 900x700 e2e (height before release equals height after release).
   - CR1 from skeptic-final-2 is fully closed and needs no further work.
2. **CR 2 is a real user-facing defect but pre-dates this round.**
   - The fix is one CSS declaration or a `preventDefault`, plus an e2e.
   - Recommendation to the human: allow it in the same PR (the project's fix-in-the-causing-PR rule) rather than a follow-up.

All gates, the red-first record, CR1 and every other observed pane behaviour are green. The outcome depends only on the shrinking-direction behaviour at narrow-desktop heights.

### Residue

- Probe user `42718ba9-730e-45de-9794-6d3eaf43f4b4` (pipeline `48cd176f-…`, source `36d8745e-…`) was deleted by exact id with `buildUserDeleteSql` on helio_hel2033. The recount is 0/0/0 and the user total is 1.
- The red-run e2e users were deleted by the spec's own cleanup.
- The throwaway worktree is removed, and its servers on 7466/10373 are stopped.
- The lane servers on 7465/10372 were left running.
- The MCP browser was not used.
