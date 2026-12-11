## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: `c5f138e5d6afb1090a1fde74611e48d860b35069`. Diff base resolved live with `resolve-review-base.sh`: `5e4b57e256849b9204156b3fd07436c38281a552` (origin/main).

### What I verified (with evidence)

- **Spawn guard and servers.** `assert-cwd.sh` returned READY. `assert-phase.sh servers` returned PASS (7465/10372). `/health` returned 200.
- **Cycle-3 diff read in full** (`git diff f04d747b3 HEAD`): `PaneSizeStore.ts` (`rebased`, and the `settle` clamp at :192-195), `PaneSeparator.tsx` (`onKeyDown` :83-101), the CSS revert, the new jest and e2e cases, DESIGN.md, design.md D3, and the spec scenario.
- **Gates, run fresh on c5f138e5d** (log: `.../evidence/.concertino/scratch/HEL-2033/sk2-gates.txt`):
  - lint 0, typecheck 0, format:check 0, check-tokens OK.
  - Targeted jest (3 workers): 18 suites, 116 tests passed. The suites were PaneSeparator, paneSize*, PaneSizeStore*, SpinePaneHandle, PipelineSpineLayout*, liveOutput and sessionStorage.
  - Not re-run: the full jest suite and the build. The scratch logs `i-*.txt` claim 1150 suites / 11744 tests and a green build, but they carry no SHA. Tying them to this HEAD rests only on mtime (12:36-12:46, after the 12:29 commit), so I do not treat them as load-bearing.
- **E2E, run fresh** (lane DB, `DATABASE_URL` exported, DEV_PORT 7465, 2 workers): `hel2033-*` plus `hel1685-draft-polish` and `hel1704-narrow-preview-title` gave **27 passed** (`.../sk2-e2e.txt`).
- **Running app** (a separate headless Chromium, real mouse and keys, a seeded 31-step pipeline with a 14-condition filter, a chart and a table). Logs: `.../sk2-probe.txt`, `.../sk2-ui.txt`, `.../sk2-centre.txt`. Each probe script is persisted beside its log.
- **CR1 (round 1) is resolved.** Sequence: Output dragged to its maximum at 1600, window shrunk to 1280, steps list moved -60 then +60.
  - After the shrink, steps reads 273/180/273 and the Output 383.
  - After the -60 drag, steps is 213 and the Output stays at 383. Stored sizes are re-based to `{outputWidth:382.7, spineWidth:213.3}`.
  - After the +60 drag, steps returns to 273 and the Output to 383, with the centre column at 320.
  - Narrow then widen with no commit still restores the stored size: 636 → 383 → 636.
- **CR3 (round 1) is resolved.** DESIGN.md and D2 now state `bodyHeight - centreColumnMin - 2` and the re-base rule.
- **CR2 (round 1) is only partly resolved.** See CR2 below.
- **Outer scroll.** At 1280x800, 1024x800 and 900x700, `.pipeline-detail-page`, `main` and `.app-body` all have scrollHeight equal to clientHeight (752/752, 652/652).
- **Phone (390x844, light and dark).** No separators, no horizontal overflow, the stacked layout is unchanged (`sk2-shot-390x844-dark.png`).
- **Visual judgment (light and dark, 1280 and 1024).**
  - Handles are invisible at rest.
  - Hover shows `--app-border-strong`, and the steps handle shows the shared focus ring.
  - Spacing between editor and preview is unchanged.
  - Light and dark are consistent with each other.
  - Screenshots: `sk2-shot-1280x800-dark.png`, `sk2-shot-1024x800-dark.png`.
- **Console.** The only errors were the existing `/schedule` 404 resource errors.
- **Residue.** User `c4eff328-3d09-4e19-9714-1d300658742b`, pipeline `4ab54103-...` and source `d7d752d4-...` were deleted by exact id with `buildUserDeleteSql` on helio_hel2033; the recount was 0/0/0. No headless browser of mine is left running. The MCP browser was not used.

### Verdict: REFUTE

### Change Requests

1. **Regression introduced by c5f138e5d: after a window shrink, the centre column is squeezed below its 320px minimum.**
   - **Cause.** `PaneSizeStore.settle` (:192-195) now reports every *unsized* pane as `clampSize(painted, min, max)`, not only the editor. That clamped value is then used as the neighbour width in `refresh()`: `spineRange(..., this.snapshots.output.applied)` at :113 and `outputRange(rect.width, spine)` at :115. The neighbour's range is therefore computed from a width that is not on screen.
   - **Repro** (reproduced twice in a fresh browser, `sk2-ui.txt` C1/C2). Nothing is stored except the steps list.
     - At 1600x900, drag the steps list to its maximum: stored `{spineWidth:480}`.
     - Shrink the window to 1280x800.
     - Result: `painted spine 376 main 260 output 340`. The steps handle reads 376/180/376 and the Output handle 280/280/280, but the Output is painted 340px wide (it is unsized, so its CSS default `clamp(340px, 28cqi, 380px)` applies).
     - The centre column is 260px, below the spec's "centre column keeps at least 320px". The editor's buttons wrap and the preview table is clipped: `sk2-C-1280-after-shrink.png`.
     - The Output's `aria-valuenow` is 60px off its real size, and its range is collapsed to 280..280.
     - The ResizeObserver re-runs on the `main` width change and settles on the same wrong state, so it does not correct itself.
   - **Before this commit** `applied = measure(id)` (340), which would have given a steps maximum of 976 - 340 - 320 = 316. A fresh load at 1280 with stored 480 does give 316/320/340 (`sk2-centre.txt`). Only the live-shrink path is broken.
   - **Breaks:** AC3 ("resizing the window clamps stored sizes back into range"), the spec's "Window shrink clamps a stored size" requirement, and the `aria-valuenow` contract.
   - **Required.**
     - Neighbour range math must use the pane's *painted* size. Keep the clamped value for what the handle reports only, for example a separate `reported` field, or the clamp applied to the editor only.
     - Add an e2e for exactly this sequence. Store the steps list at its maximum at 1600, shrink to 1280, then assert that `.spine-body__main` width is at least 319.5 and that the Output's `aria-valuenow` matches its painted width.
2. **Unsized editor above its range (narrow desktop): a pointer drag jumps against the pointer, and `aria-valuenow` misreports by up to 96px.**
   - **Context.** Round-1 CR2 asked that a key never move the handle against its arrow. Keys are fixed: ArrowDown is a no-op and ArrowUp commits 269 or 169. The pointer path has the same defect.
   - **Cause.** `PaneSeparator.onPointerDown` starts from the painted size (`getStartValue()`), and `onPointerMove` clamps into `[min, max]`. On the first pixel the size drops to `max`.
   - **Repro** (`sk2-ui.txt`, section D; Output section open, nothing stored).

     | Viewport | Before | After a **6px downward** drag | Editor moved | Handle report before |
     | --- | --- | --- | --- | --- |
     | 1024x800 | editor 290, preview 128 | editor 285 | 5px up | 285/96/285 |
     | 900x700 | editor painted 281, preview 37 | editor 185 | **96px up** | **185**/96/185 |

     At 900x700 the handle reports 185 while the editor is 281.
   - **Breaks:**
     - "Dragging a handle SHALL resize its pane, following the pointer".
     - "aria-valuenow … in CSS pixels of that pane's size".
     - At 900x700 the first interaction most users will make moves the editor sharply the wrong way.
   - **Required.** While a pane is unsized and painted above its range maximum, keep the handle and the pane consistent. For example:
     - report `aria-valuenow` as the painted size and `aria-valuemax` as `max(rangeMax, painted)`;
     - start drags and keys from the painted size;
     - clamp moves toward `max(rangeMax, start)`, so the editor only moves with the pointer or arrow (End and growing never exceed the painted default).

     Add an e2e at 900x700 (Output open, nothing stored): a 6px downward drag must not reduce the editor's height, and `aria-valuenow` must be within 1px of the painted editor height.

### Non-blocking notes

- **900x700 preview shows only its title row** (37px, no data rows) when the editor is unsized. The CSS here is unchanged from main and HEL-1704 deliberately keeps that title row, so this is pre-existing and I accept it as such. Sizing the editor once gives the preview its 133px.
- **Re-base trade-off.** A commit on any pane re-bases every other pane, including a stored editor height clamped on a short window. So a steps-list drag on a short window permanently lowers the user's chosen editor height. This is the documented D3 rule and acceptable, but it is a real loss of preference worth noting.
- **Output headroom at 1280x800** (+43px with default panes). I agree with round 1 that this is non-blocking: the steps list or the context list can give the Output room.
- **No cycle-3 evaluation report.** The change dir has `evaluation-1.md` and `evaluation-2.md` only, so c5f138e5d appears to have reached this gate without an evaluator report of its own. The orchestrator should confirm the gate chain.
- **Evidence integrity.** Both change requests rest on numeric output (aria triples, `getBoundingClientRect` widths and heights, stored JSON) quoted above and reproduced in two independent browser runs, not on mtime ordering. The only mtime-based inference (the `i-*.txt` gate logs) is disclosed above and not relied on.
- **Durable evidence.** All of it is under `/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/.concertino/scratch/HEL-2033/`:
  - `sk2-C-1280-after-shrink.png`, `sk2-ui.txt`, `sk2-ui.cjs`, `sk2-centre.txt`, `sk2-probe.txt`
  - `sk2-900x700-light-open.png`, `sk2-shot-1280x800-dark.png`, `sk2-shot-1024x800-dark.png`, `sk2-shot-390x844-dark.png`
  - `sk2-gates.txt`, `sk2-e2e.txt`
