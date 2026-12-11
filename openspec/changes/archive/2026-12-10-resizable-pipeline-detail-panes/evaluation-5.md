## Evaluation Report — Cycle 5 (evaluation-5.md)

This is the owner's second and final extension round. Its scope is the two change requests in evaluation-4.md.

- **Reviewed HEAD:** `36f6311e341fc9811eb79678df259bad20df7633`.
- **Base:** resolved live to `e1b5d362ba58767de4fa274929bcd1b557fc9338` (origin/main). The branch is 0 commits behind it.
- **Commits reviewed:**
  - `0a1559fd4`: red-first e2e.
  - `31dba1478`: the fix.
  - `36f6311e3`: a merge of origin/main whose only change is `e2e/shard-weights.tsv`.

Evidence log (every number below comes from it): `/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/.concertino/scratch/HEL-2033/ev5-results.txt`. The probe `ev5-probe.cjs`, the clean-up script `ev5-cleanup.cjs` and the screenshots `ev5-*.png` are persisted alongside it.

### Phase 1: Spec Review — PASS

**evaluation-4 CR1 is closed. A drag now paints exactly what it commits, and stored sizes stay inside the range.**
- At 900x700 (light and dark), with the Output section open and nothing stored, the unsized editor starts at 281. Its handle reads `281/96/281`.
  - A 30px upward drag reads 185 while the pointer is down and 185 after release. It stores `{editorHeight:185}`.
  - A downward drag and ArrowDown are no-ops and store nothing. Nothing moves against the pointer.
  - ArrowUp lands at 185 and stores 185; the preview gets its 133px. A second ArrowUp moves exactly 16px, to 169.
  - End goes to 185, Home to 96, and a double-click restores 281 with nothing stored.
- At 1280x800, in both themes, the editor follows the pointer in both directions:
  - a 30px drag up gives 253.9 during and after the drag;
  - a 30px drag down gives 313.9 during and after;
  - each arrow key moves 16px (300 and 268);
  - End goes to 486 and Home to 96.
- **The spec line "following the pointer, within the pane's range" now holds.** The one jump left: at 900x700 the first shrinking pixel or key lands on the range maximum (281 to 185). The unsized default sits above the range, so some jump is unavoidable, and it is in the pointer's direction.
- **design.md D3 and DESIGN.md (around :1103-1108) now describe the actual behaviour.**

**evaluation-4 CR2 is closed. A double-click followed by a drag now works.**
- At 1280 and at 900x700, in both themes, I double-clicked each handle (steps list, editor and Output) and then dragged it. All three resized.
  - In each, the size during the drag equalled the size after release.
  - Steps list: 273.3 to 313.3 at 1280, and 240 to 276 at 900.
  - Output: 340 to 400 at 1280, and the bar went 200 to 230 at 900.
- After each double-click, `getSelection().type` is `None`. Before this fix it was `Range`, and the next drag ended in a `pointercancel`.

**The cycle-4 CR1 fix has not regressed.** With the steps list stored at its maximum at 1600 and the window shrunk to 1280, the steps list is 316, the centre column 320 and the Output 340. The Output handle reads `340/280/340`.

**Scope, constraints and file sizes.** No scope creep. `CONSTRAINTS` is empty. No file this PR creates or grows is over about 400 lines; the largest are `PipelineSpineLayout.tsx` at 386, the e2e handles spec at 310, and `PaneSizeStore.ts` at about 258.

### Phase 2: Code Review — PASS

**Gates, run fresh on 36f6311e3:**

| Gate | Result |
| --- | --- |
| `npm run lint` | 0 |
| `npm run format:check` | 0 |
| `npm run check:tokens` | OK |
| `npm run typecheck` | 0 |
| `npm --prefix frontend run build` | 0 |
| `npm test` (3 workers), root | 128 suites / 1309 tests passed |
| `npm test` (3 workers), frontend | 1151 suites / 11770 tests passed |

**The red-first record is genuine (verified independently):**
- I created a throwaway worktree detached at 0a1559fd4 (a61cb7d04's code plus the four new tests) and ran it on its own servers, 7466/10373, against helio_hel2033. The backend code is identical, and the spec is unchanged up to HEAD.
- Result: **4 failed, 12 passed**, matching the executor's c5-red.txt:

  | Test | Expected | Received |
  | --- | --- | --- |
  | :207 shrinking drag | ≤ 1 | 66 |
  | :232 ArrowUp | 185 | 265 |
  | :255 drag after double-click, 1280 | > 293.27 | 273.27 |
  | :255 drag after double-click, 900 | > 260 | 240 |
- Afterwards the servers were stopped with `stop-servers.sh` and the worktree removed.

**The 269 to 274 change in `PaneSeparator.test.tsx:113` is justified and is not a regression.**
- The setup paints the pane at 290 with a maximum of 285 and no `rangeMax`.
- The old code started a key from the clamped 285, so ArrowLeft gave 269. That is a 21px move for one 16px key.
- The new code starts from the painted 290 and ArrowLeft gives 274: exactly one step in the arrow's direction, and inside the range.
- The key-direction guard still holds: the same test still asserts that ArrowRight commits nothing.
- The two new jest cases pin the `rangeMax` behaviour, which also covers the earlier suggestion to test `endValue`:
  - a growing key or pointer move does not grow the pane;
  - the first shrinking key or pixel lands on 185;
  - End goes to `rangeMax`.

**The code is correct for all start positions.**
- The rule is `clamp(size, start) = start > limit && size >= start ? start : clampSize(size, min, limit)`.
- A pane that starts inside the range behaves exactly as before, which the 1280 numbers confirm.
- `commit` clamps to `[min, max]`, so `settle` always applies exactly what was stored.
- `user-select: none` is a single declaration on `.pane-separator`, and check:tokens is clean.

### Phase 3: UI Review — PASS

**Environment:** headless Chromium against DEV_PORT 7465, which I confirmed was my lane's port, using a real mouse and keyboard. The test pipeline had 31 steps, a 14-condition filter, a chart and a table.

- **Viewport coverage:**
  - 900x700 and 1280x800, in light and dark: every drag measured the same during the drag and after release.
  - Outer scroll at 900x700: 652/652 on `.pipeline-detail-page`, `#app-main-content` and `.app-body`.
  - Outer scroll at 1280x800: 752/752 on the same three.
  - Phone, 390x844 light and dark: 0 separators and no horizontal overflow.
- **The wider e2e run on the tip** (lane DB, 2 workers): **67 passed**, none flaky.
  - All three hel2033 specs; the handles spec now has 16 tests.
  - hel1685-draft-polish and hel1704-narrow-preview-title.
  - Both hel1579 specs and hel1608-compact-row.
  - hel1684-draft-structural-desktop and hel1705-live-output-refresh.
  - The drag-cost probe measured a p95 of 16.8ms for each handle.
- **Console:** 7 "Failed to load resource: 404" resource errors, the same class as in every earlier round (skeptic-final-2 attributed them to `/schedule`). There were no page errors.

### Overall: PASS

### Non-blocking Suggestions

- During a shrinking drag at 900x700, `aria-valuemax` stays at the painted 281 until release and only then drops to 185. `aria-valuenow` always matches the painted size. A screen reader would only notice this mid-drag. It could be refreshed on the first in-range frame, but it is cosmetic.
- **Process note:** the red re-run used one shell pipe (`playwright … | grep`) to trim the output. Neither the result nor the evidence depends on it: the 4 failures with their Expected/Received values are copied verbatim into the evidence log.

### Residue

- My probe user `b83efe18-38ae-46c0-bb5c-c81f46fdb5e6` (pipeline `f8e2a333-…`, source `1d9cca69-…`) was deleted by exact id with `buildUserDeleteSql` on helio_hel2033. The recount is 0/0/0 and the users total is 1.
- The e2e users were removed by the specs' own clean-up.
- The throwaway worktree and its servers are gone.
- The lane servers on 7465/10372 were not touched.
- The MCP browser was not used.
