## Skeptic Report — final gate (round 3, skeptic-final-3.md)

- **Reviewed HEAD:** `36f6311e341fc9811eb79678df259bad20df7633`.
- **Diff base:** resolved live with `resolve-review-base.sh` to `e1b5d362ba58767de4fa274929bcd1b557fc9338` (origin/main).
- **Scope of review:** the whole change (38 files, +3231/-32) against ticket.md and the spec delta, not only the cycle-5 commits.

Evidence directory (all paths durable, persisted with `persist-evidence.sh`):
`/home/matt/Development/helio/.concertino/runs/HEL-2033/evidence/.concertino/scratch/HEL-2033/`. In the rest of this report, `sk3-*` names are files in that directory.

### What I verified (with evidence)

**Guard, servers and code**
- `assert-cwd.sh` returned READY. `assert-phase.sh servers` (7465/10372) returned PASS.
- I read the core diff in full: `PaneSeparator.tsx/.css`, `paneSeparatorMath.ts`, `PaneSizeStore.ts`, `paneSizeRanges.ts`, `paneSizesStore.ts`, `SpinePaneHandle(s).tsx`, `SpineOutputSlot.tsx`, the `PipelineSpineLayout.css` changes and the DESIGN.md entry.
- Drag frames only call `style.setProperty`, and `refresh` is suppressed while previewing. Only the handles subscribe to the store (`useSyncExternalStore`), so the layout, editor and list hold no size state in React.

**File sizes (fix-in-PR rule)**
- No file this PR creates or grows is over about 400 lines. The largest are `PipelineSpineLayout.tsx` at 386 (374 on base), the handles e2e at 310, `PipelineSpineLayout.css` at 297 and `PaneSizeStore.ts` at 258.
- DESIGN.md is 2125 lines, but it is a pre-existing document and grows by 32.

**Gates, run fresh** (`sk3-gates.txt`)
- Typecheck: 0. Lint: 0.
- Targeted jest (3 workers): 18 suites, 118 tests passed.
- Playwright on the lane DB (2 workers): 33 passed in 2.9m, none flaky. The run covered all three hel2033 specs, hel1704-narrow-preview-title and hel1685-draft-polish.
  - The spec logged scrollers at 752/752 for both 1280x800 and 900x800.
  - Drag-cost p95 was 16.7–16.8ms for each handle.
- I relied on evaluation-5's pasted results for the full jest suites and the build (1151 / 1309 suites, build 0). That report states its reviewed SHA as `36f6311e3`, the same HEAD I reviewed.

**Running app**

I used my own headless Chromium with a real mouse and keys, on a seeded pipeline with 31 steps, a 14-condition filter, a chart and a table (`sk3-probe.cjs`, which writes `sk3-probe.txt`; `sk3-disc.cjs`, which writes `sk3-disc.txt`).

AC traces:

- **AC1: handles, keyboard and labels.**
  - At 1280x800 the three column-layout separators are present: steps `273/180/316`, editor `284/96/486`, Output `340/280/383`. The fourth (the disclosure Output bar) appears at 1024 once the section is open: `200/120/357`, labelled "Resize output pane".
  - Steps list keys: ArrowRight +16 (289), Shift+ArrowLeft −64 (225), Home 180. A double-click resets to 273, stores nothing, and leaves `getSelection().type` as `None`.
  - Output: ArrowLeft makes it 16px wider (356).
  - The focus ring is the shared ring on the 8px strip (`sk3-1280-light-steps-focused.png`).
- **AC2: the outer container never scrolls.** With a 31-step list and a tall filter config, `.pipeline-detail-page`, `#app-main-content`, `.app-body` and `html` all have scrollHeight equal to clientHeight. The probe found 0 ancestor scrollers of `.spine-body` overflowing at every size I tried:

  | Viewport | Outer scroller (scrollHeight/clientHeight) |
  | --- | --- |
  | 1280x800 | 752/752 |
  | 1280x560 | 512/512 |
  | 1024x768 | 720/720 |
  | 1024x600 | 552/552 |
  | 1024x560 | 512/512 |
  | 900x700 | 652/652 |
  | 900x520 | 472/472 |
  | 1440x480 | 432/432 |

  This also holds with the editor and the disclosure pane at their limits (End). Content scrolls inside its pane: the steps pane is 2192/663 and the editor 1723/284.
- **AC3: minimum and maximum sizes hold, and a window resize clamps.**
  - Every `aria-valuenow` I read was within its `[min, max]`.
  - A stored `editorHeight` of 404 is applied at 286 at 1280x600 (the preview keeps 133). Going back to 800 restores 404, and a reload keeps it.
  - A stored Output width survives the flip to 1024 with no third track (`244.797px 475.203px 0px`), and comes back at 1280.
- **AC4: the chart grows, live.** During a held 120px drag of the Output handle, the chart goes from 281x194 to 324x207 before release (the Output is at its 383 maximum and the centre column at 320). This is the same in light and dark.
- **AC5: phone layout.** At 390x844, light and dark: 0 separators, no `.spine-body`, no horizontal overflow, and the stacked layout is unchanged (`sk3-390-dark.png`, `sk3-390-light.png`).

Other checks:

- **Persistence per user and double-click reset across a reload.** The e2e specs cover these and passed.
- **No re-render per pointer move.** The `paneRenders` jest test passed, and the code agrees with it (see "Guard, servers and code" above).

**Prior change requests, rechecked independently**

| Change request | How I rechecked it | Status |
| --- | --- | --- |
| skeptic-final-1 CR1 (neighbour ratchet) | Narrowing 1600 to 1280 left the steps list and Output at 273 and 383; no lock | Closed |
| skeptic-final-1 CR2 (editor `aria-valuenow` above its maximum) | At 1024 and 900 the editor handle reports its painted size, with the maximum widened to it (`290/96/290`, `281/96/281`) | Closed |
| skeptic-final-1 CR3 (DESIGN.md out of date) | The formulas in the entry match `paneSizeRanges.ts` | Closed |
| skeptic-final-2 CR1 (centre column squeezed after a window shrink) | Also covered by e2e | Closed |
| skeptic-final-2 CR2 (pointer drag against the pointer) | e2e plus evaluation-5's red/green record; at 1024 and 900 a shrinking key lands in range and a growing key is a no-op | Closed |
| evaluation-4 CR1 (paint ≠ commit) | 1024 disclosure bar dragged up 50: 250 during the drag and 250 after release | Closed |
| evaluation-4 CR2 (dead handle after a double-click) | Selection type is `None` after a double-click, and the next drag resizes | Closed |

**Visual judgment** (screenshots I looked at: `sk3-1280-light-steps-focused.png`, `sk3-1280-dark-mid-drag.png`, `sk3-1024x768-dark-open.png`, `sk3-disc-1024x768-light-end.png`, `sk3-390-dark.png`)
- Handles are invisible at rest. A drag or hover draws the `--app-border-strong` hairline.
- Tokens are used throughout (`--space-*`, `--motion-*`, `--app-focus-ring`). Editor-to-preview spacing stays one `--space-3`.
- The disclosure bar sits on the section's existing top border.
- Light and dark are consistent with each other and with the sibling context-list splitter.

**Console, residue and constraints**
- **Console:** the only errors were the existing `/schedule` 404 resource errors on 7465 (13 of them). There were no page errors.
- **Residue:** my probe user `e448433b-b2a9-487b-a5a4-ecf354f184cd` (pipeline `c7acc687-…`, source `d5d48049-…`) was deleted by exact id with `buildUserDeleteSql`. The recount on `helio_hel2033` is 0/0/0 (`sk3-cleanup.cjs`). The e2e run removed its own 33 users. I did not use the MCP browser, and no browser of mine is left running.
- **Constraint slip:** my one targeted jest call piped its output through `tail` (the command also ran typecheck and lint). The counts quoted are jest's own summary lines and do not depend on the pipe.

### Verdict: CONFIRM

### Non-blocking notes
- **DESIGN.md and code comments overstate one guarantee.**
  - Both say the open narrow-desktop Output section "can never squeeze the preview" (DESIGN.md entry; also the `disclosureOutputRange` comment in `paneSizeRanges.ts`). That holds only once the editor is sized.
  - With the editor unsized, Output End at 1024x768 gives editor 192 and preview 37, the title row only (`sk3-disc.txt`, `sk3-disc-1024x768-light-end.png`). Nothing clips or overflows, and the editor handle (`192/96/192`) can give the room back.
  - This is the narrow-desktop "editor wins" rule HEL-1704 already uses: at 900x700 the default is also title-only. A one-clause wording fix would make the binding doc exact.
- **Partly clipped header row at intermediate heights.** At some preview heights in the disclosure layout (46px after the bar is dragged up 50 at 1024x768), the preview shows its title plus a header row clipped halfway (`sk3-1024x768-dark-open.png`). This is the ordinary edge of a scrolling pane, not a defect, but snapping the preview to its title row could read cleaner.
- **Resizing the window during a drag.** If the window is resized while an Output drag is held (1600 to 1280), the centre column is transiently 90px until release, because the clamp waits for the drag to end. On release it settles correctly (centre 320, Output 383). This is a rare edge case.
- **Output headroom at 1280x800 with the context list open** is still +43px (chart 281x194 to 324x207). I agree with both earlier rounds that this is acceptable: narrowing the steps list or collapsing the context list gives the Output 136–245px more.
- **Evidence integrity.** Every conclusion rests on numeric output (aria triples, bounding boxes, scroll heights and stored JSON) that I captured in this round. None depends on mtime ordering.
