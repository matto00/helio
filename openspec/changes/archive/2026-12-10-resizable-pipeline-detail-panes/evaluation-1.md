## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `5fd89d0baecd1315325cacba03f64f2660c40a0e`. The diff base was resolved live with `resolve-review-base.sh`: `fdca1a0760b196cebe39675f5ba0dfd663c4725a`. The branch has 4 commits and 33 files.

### Phase 1: Spec Review — PASS
Issues: none blocking.
- **AC1 (four handles, keyboard, labels): met.** In the running app at 1280x800 there are three separators: "Resize steps list" and "Resize output pane" (vertical) and "Resize step editor and preview" (horizontal). Each has `aria-controls` and `aria-valuenow/min/max`. At 900x800, opening the Output section adds a horizontal "Resize output pane". ArrowLeft/Right, ArrowDown, Home, End and Shift each moved the pane by the expected px, and the focus ring is visible (light theme).
- **AC2 (outer container never scrolls): met.** The e2e probe enumerates every ancestor scroller and passes at 1280x800 and 900x800. My own probes on the branch found no overflowing ancestor at:
  - 1280x600 with the editor at its maximum
  - 1024x520 (disclosure layout)
  - 900x800 with the Output section open at its 424px maximum

  The premise was already green on main. The executor recorded this honestly (red-e2e.txt, tasks 1.4 and 3.1 M4).
- **AC3 (min/max, window clamp): met.** At 1600x900 the Output was set to End = 720. Resizing to 1280x800 clamped the applied width to 476 (aria-valuenow 476 = aria-valuemax, centre 320). The stored value stayed `outputWidth: 720`. At 1280x600 the editor clamped to 286, with the preview at 133.
- **AC4 (chart larger, live): met.** At 1280x800, Output End took the canvas from 281x194 to 324x207 (card 233). At 1600x900, End = 720 gave a 661x432 canvas (card 458). The e2e "wider and taller mid-drag" test passed in my run.
- **AC5 (phone): met.** At 390x844 the stacked layout renders, with no `.spine-body` and zero separators.
- Tasks are all checked and match the code. Deviations from the design are recorded in tasks.md:
  - D1 gained an `onCancel` prop.
  - D10's editor rule is `flex: 0 1 var(--size)` rather than `0 0`. It behaves the same because the store clamps.
  - The check-tokens allowlist and sessionStorageAllowlist entries were edited.
- No scope creep. Planning artifacts reflect the shipped behaviour. `CONSTRAINTS` in workflow-state.md is empty.

### Phase 2: Code Review — PASS
Gates, run fresh in `WORKTREE_PATH` (log: `/home/matt/Development/helio/.concertino/scratch/HEL-2033/eval-gates.txt`):
- `npm run lint` 0
- `npm run format:check` 0
- `npm run typecheck` 0
- `node scripts/check-tokens.mjs` 0
- `npm --prefix frontend run build` 0
- `npm test`: root 128 suites / 1309 tests, frontend 1136 suites / 11672 tests, all passed (3 workers, nice 19)

E2E, run fresh on the lane DB with `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2033?user=$USER`, DEV_PORT 7465 and 2 workers. It covered the hel2033 specs, hel1579-pipeline-spine*, hel1632-live-output*, hel1685, hel1704, hel1705, hel1608-spine* and hel1733-draft-outputs*: **93 passed, 0 failed** (log: `/home/matt/Development/helio/.concertino/scratch/HEL-2033/eval-e2e.txt`). Measured frame cost: mean 16.7–16.8ms, p95 16.8ms.

Checklist:
- **CONTRIBUTING [mechanical]:** no inline FQNs, imports at the top. `PipelineSpineLayout.tsx` grows 374 → 394, under the ~400 split line. Every new file is ≤ 219 lines. Ticket-ref comments state their decision inline.
- **DESIGN [mechanical]:** tokens only (`--space-1/2/3/4`, `--app-border-strong`, `--app-focus-ring`, `--motion-*`). There is a local `z-index: 1` with in-tree precedent. The hairline is transparent at rest, and DESIGN.md has a new entry.
- **Separation:** the pane-size math (`paneSizeRanges`), persistence (`paneSizesStore`), the external store (`PaneSizeStore`) and the generic primitive (`shared/ui/PaneSeparator`) are cleanly split. `shared/ui` does not import from a feature.
- **Re-renders:** `PipelineSpineLayout` holds no size state. The render-count jest test mocks `PipelineSpine`, `StepCardFocused` and `StepPreviewTable`. Executor mutation M1b turned it red.
- **Error handling:** malformed, unavailable or quota-exceeded storage reads as empty or is ignored. Each case is unit-tested.
- **Gate-chain edit:** `scripts/check-tokens.mjs` is a data-only ALLOWLIST addition, and design.md's gate-chain checklist covers it. `sessionStorageAllowlist.ts` is data-only.
- **D7 guard:** the executor's claim was judged rather than trusted. The design's own mutation (removing `min-height: 0` on `.spine-body`) does not exercise the probe. The executor substituted a realistic regression: the steps column losing `min-height: 0` / `overflow-y: auto` makes the page scroll (2281 vs 752). The probe also enumerates ancestors at runtime rather than using a fixed list. I accept it as a meaningful guard against the regression class the ticket names.
- **Process:** the `--no-verify` red commit d01ed92f3 is called out in tasks.md and followed by a commit that passes the full hook, which matches the CLAUDE.md bypass policy. The `sed -i` use is a command-shape breach with no trace in the diff; I note it but do not count it as a code finding.

### Phase 3: UI Review — PASS
I checked the running app on DEV_PORT 7465 (backend health 200, `assert-phase.sh servers` PASS) in the shared MCP browser, on my port only:
- dark 1280x800
- light 1280x800 with a focused handle
- dark 900x800 disclosure open and at its maximum
- 1024x520
- 1600x900
- 390x844 light

Handle placement matches the boundaries exactly:
- steps handle centre 577 = spine right edge 577
- Output handle centre 804 = Output left edge 804 after the clamp

Double-click reset returned the disclosure section to 200 and the editor to content sizing (290 capped), and removed the fields from storage. The only console error on 7465 was the existing 404 on `/schedule`, which is pre-existing and normal for an unscheduled pipeline.

My pointer drags used Playwright's real mouse through the e2e suite (mid-drag chart growth, drag limits, no-move click). The MCP browser has no raw mouse-down tool.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- **Output headroom (for the skeptic, design judgment).** At 1280x800 with the context list open and the default steps list, the Output can grow only +43px (340 → 383; chart 281x194 → 324x207). The AC holds, but "so a chart can be made larger" is only meaningfully true after narrowing the steps list (+136) or collapsing the context list (+245). The skeptic should rule on whether the 320px centre minimum is right.
- **Preview minimum in the disclosure layout.** `DISCLOSURE_REST_MIN = 240` (`paneSizeRanges.ts`) is less than what the centre column needs for the editor minimum plus the preview minimum plus gap and padding (96 + 133 + 12 + 32 = 273). At 900x800 with the Output section at its 424px maximum, the preview measured 98px, below the 133px `PREVIEW_TITLE_ROW + PREVIEW_ROWS_MIN` the editor range reserves. About two rows stay visible, so "some rows" holds, but the two constants disagree. Consider deriving the disclosure max from them.
- **A drag that never ends leaves the store stuck.** `PaneSizeStore.preview` sets `previewing = true`, and only commit, cancel or reset clear it. If a handle unmounts mid-drag (for example the step is deselected), every later `refresh()` returns early, so window-resize clamping stops until the next commit. Clearing `previewing` in the handle's unmount cleanup would close this.
- **No-op keys store a value.** A key press at a limit (ArrowRight with the steps list already at max) still commits a stored px value. That turns a responsive default into a fixed size without visibly changing anything. Consider skipping `onCommit` when the clamped value equals the start value.
- **Tab order.** The steps-list and column-Output handles render after the Output content (`SpineColumnHandles` is the last child of `.spine-body`), so the steps-list handle is reached by Tab after all Output controls.
- **Stale prose in `evidence/red-e2e.txt`.** It still says the `.spine-body` `min-height` mutation "must turn it red". tasks.md 3.1 records that it does not and names the real mutation, so the evidence file should be aligned.
- **Classic scrollbar overlap is unverified.** The handle overlap with the steps scrollbar could not be checked: the test browser draws overlay scrollbars (scrollbar width 0). With overlay scrollbars the outer 3px of the steps column hits the handle.

Evaluator residue: one throwaway user, `64347bc3-8ac8-41a9-b162-0cf2defa0f86`, plus its source and pipeline. It was deleted by exact id on helio_hel2033 using the repo's `buildUserDeleteSql`, and a post-delete count of 0 was verified. Dev servers on 7465/10372 were left running for the skeptic.
