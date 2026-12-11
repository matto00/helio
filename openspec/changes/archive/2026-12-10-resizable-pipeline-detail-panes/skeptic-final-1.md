## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `f04d747b37d13859324f3b6bbf0f81bdc3bd7b67`. Diff base resolved live with `resolve-review-base.sh`: `5e4b57e256849b9204156b3fd07436c38281a552` (origin/main).

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` returned READY. `assert-phase.sh servers` returned PASS (7465/10372), and `/health` returned 200.
- **Diff read in full.** I read `PaneSeparator.tsx/.css`, `paneSeparatorMath.ts`, `PaneSizeStore.ts`, `paneSizeRanges.ts`, `paneSizesStore.ts`, `usePaneSizeController.ts`, `SpinePaneHandle(s).tsx`, `SpineOutputSlot.tsx`, the `PipelineSpineLayout.tsx/.css` changes, `LiveOutputBody`/`LiveOutputRender`, `DESIGN.md`, the session allowlist and `check-tokens.mjs`. Every file is under 400 lines; the largest is `PipelineSpineLayout.tsx` at 386.
- **Jest, run fresh** (3 workers, nice 19). PaneSeparator, paneSizeRanges, paneSizesStore, SpinePaneHandle, PipelineSpineLayout, liveOutput and sessionStorage: 17 suites, 113 tests, all passed.
  - The render-count test (`PipelineSpineLayout.paneRenders.test.tsx`) counts renders of mocked `PipelineSpine`, `StepCardFocused` and `StepPreviewTable` across 50 pointermoves, the flushed rAF frames and the pointerup.
  - The code agrees with the test: `PaneSizeStore.preview` only calls `style.setProperty`, and `usePaneSizeController` holds no React state. I accept the "zero extra renders" claim.
- **E2E, run fresh** on the lane DB (`DATABASE_URL` exported, `DEV_PORT=7465`, 2 workers): `e2e/hel2033-pipeline-resizable-panes*` 19 passed in 1.4m. Log: `.concertino/scratch/HEL-2033/skeptic-e2e.txt`. I did not re-run the evaluator's 95-test pipeline regression set; I rely on its pasted log.
- **Running app, 1280x800 dark** (a seeded pipeline with 31 steps, a 14-condition filter, a chart and a table Output):
  - Four separators are present, with labels, orientation and values: steps 273/180/316, editor 284/96/486, Output 340/280/383.
  - The page, `main` and every ancestor scroller have scrollHeight == clientHeight (752/752). The steps pane scrolls inside itself (2192/663).
  - Chart canvas sizes:
    - Default: 281x194.
    - Output at its maximum with the default steps list: 324x207.
    - Steps list at 180, Output at its maximum (476): 417x269.
    - At 1600x900, Output at 636: 577x376.
  - Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/e2e-evidence/HEL-2033-skeptic/skeptic-1280-dark-spinemin-outmax.png`.
- **Window resize.** At 1600 I set the Output to 636 and then narrowed the window to 1280. The applied size became 383, `aria-valuenow`/`valuemax` both read 383, the centre column stayed at 320, and the stored size stayed 636 (D3 as designed).
- **Narrow desktop, 1024x800 light, disclosure layout.** The grid is `244.797px 475.203px 0px` (no third track). With the Output open there are three handles, and the Output handle is horizontal and labelled "Resize output pane". The page does not scroll (752/752).
- **Phone, 390x844.** No separators, no `.spine-body`, no horizontal overflow.
- **Visual judgment, light and dark, from screenshots I looked at.**
  - Handles are invisible at rest, so the panes look the same as on main.
  - The focus ring is the shared ring on an 8px strip.
  - Tokens are used throughout (`--app-border-strong`, `--space-*`, `--motion-*`, `--app-focus-ring`).
  - Light and dark are consistent with each other.
- **Console on 7465.** The only errors are the existing `/schedule` 404s. The other errors in the shared browser come from port 7464 (another lane).
- **Residue.** My user `0e69a6ea-51ba-4f73-8ac5-1ecb74abbe15`, pipeline `1a935eee-...` and source `9078907d-...` were deleted by exact id with `buildUserDeleteSql`; a post-delete count is 0/0/0. I cleared the browser's pane-size and theme keys and left it on `about:blank`.

### Verdict: REFUTE

### Change Requests

1. **After the window narrows, a stored size larger than the available room locks the neighbouring pane. Its handle becomes one-way, and the other pane changes size without being touched.**
   - **Repro (real mouse, fresh browser, reproduced twice).** I reproduced it once with real keys in the shared browser, and once with real mouse drags in a separate Chromium. Script and output: `/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/e2e-evidence/HEL-2033-skeptic/skeptic-ratchet.cjs` and `.../skeptic-ratchet.txt`.
     ```
     1600 output dragged to max   steps 340/180/340  output 636/280/636  stored {outputWidth:636}
     1280 after window shrink     steps 273/180/273  output 383/280/383
     1280 steps dragged 60px left steps 213/180/213  output 443/280/443
     1280 steps dragged 60px back steps 213/180/213  output 443/280/443
     ```
   - **Effect.**
     - After the shrink, the steps list has `aria-valuenow == aria-valuemax`, so it cannot be widened at all.
     - Each narrowing is permanent: the Output, still chasing its stale stored 636, grows into the room that was freed (343 → 443 without the user touching it). The steps list's maximum then drops to its new width.
     - Home on the steps list makes it 180/180/180, a pane with no range left.
     - The same happens the other way round with a stored steps-list width larger than the room (`PaneSizeStore.refresh` settles each pane from the other's applied size).
   - **Why this blocks.** It is a common path: widen the Output on a monitor, then use a laptop or a half-screen window. The ticket says each pane is resizable with sensible limits and that "resizing the window clamps stored sizes back into range". D3 deliberately keeps the stored value, and this lock is what that choice produces.
   - **Required.** A user resize of one pane must never take away the other pane's room. For example:
     - on any commit (drag, key or reset), re-base every other pane's stored size to its currently applied size, or
     - stop a pane from growing past its applied size because a neighbour shrank.

     Add an e2e for exactly this sequence (store the Output at its maximum at 1600, narrow to 1280, drag the steps list 60px left and then 60px right; assert it returns and the Output does not change). Keep the existing narrow-then-widen restore assertion only if it can still pass.
2. **Narrow desktop: the editor handle reports `aria-valuenow` above `aria-valuemax`, and ArrowDown shrinks the editor.**
   - **Repro.** At 1024x800 with the Output section open and no stored sizes, the editor separator reads 290/96/285. The editor is 290px and the preview 128px, below the 133px `PREVIEW_MIN` the range is meant to keep. Reproduced after a 1s settle.
   - **Cause.** The disclosure CSS floor (`max(45%, 290px)`) exceeds `editorRange`'s maximum.
   - **Effect.** ArrowDown ("move the handle down") commits 285 and moves the handle UP (290 → 285). This contradicts the spec: "the arrow keys along the handle's axis SHALL move the handle 16px in the arrow's direction". `aria-valuenow` outside min..max is also an invalid separator state.
   - **Required.** Make the reported and committed values consistent. Either:
     - the range's maximum is never below the pane's current default size, or
     - a key never moves the handle against its arrow (start from `min(start, max)`).

     Add a jest or e2e case for this geometry.
3. **DESIGN.md is out of date.**
   - **Problem.** The "Pipeline detail panes" entry (DESIGN.md, around lines 1087–1107) gives the narrow-desktop Output section's maximum as "body height - 240". Cycle 2 replaced that with `bodyHeight - centreColumnMin - 2` (`paneSizeRanges.ts`: editor min, preview min, gap and padding, about 275 at 900x800). DESIGN.md is the binding standard, so it must state what the code does.
   - **Required.** Fix the entry, and the matching D2 row in design.md if it is kept as reference.

### Non-blocking notes

- **Output headroom at 1280x800** (open question to the skeptic). With the context list open and the default steps list, the chart grows only from 281x194 to 324x207 (+13px tall). That is technically "larger" but barely visible.
  - It becomes meaningful once the steps list is narrowed (417x269) or the context list is collapsed, and at 1440 and wider (1600: 577x376).
  - I accept keeping the 320px centre minimum: the 320px editor is already tight, and filter rows wrap there.
  - Consider, as a follow-up, letting an Output drag past its maximum narrow the steps list toward its minimum, so a user who wants a bigger chart does not have to discover a second handle.
- **Steps handle over a classic scrollbar.** Still not verified: both the MCP browser and headless Chromium draw overlay scrollbars (`offsetWidth - clientWidth` = 1, the border). The hit area covers x 573–581 against a spine right edge of 577, so it covers about 4px of a classic scrollbar's outer edge. The thumb stays grabbable, so this is acceptable.
- **The outer-scroll premise was partly false on main.** I accept keeping the probe as a guard; the recorded `.spine-body__spine` mutation is the right one.
- **Process.** Two red commits used `--no-verify`, which the tasks record and the following commits pass. `sed -i` was used twice against the command rules. These are process notes only; the resulting files are lint- and format-clean.
- **Evidence integrity.** My conclusions rest on numeric output (aria values, canvas sizes, stored JSON) quoted above, not on mtime ordering.
