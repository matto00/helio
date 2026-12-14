## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 5203e76fbab516dc4d5ae87f5101eacd5e990441. Base (live-resolved): dfe26be6305ce4c8b41af30a3d71410ac7f0234d.
Diff: ConfirmInline.tsx/.css, two guard tests, new e2e `e2e/hel2054-confirm-row-narrow.spec.ts`, red-run.txt, tasks.md,
files-modified.md.

### Phase 1: Spec Review — PASS
- AC1 (labels on one line, or a deliberate stack, at 390 px): met. The pair wrapper `.ui-confirm-inline__actions` (nowrap,
  flex-shrink 0) wraps below the prompt as a unit when it does not fit (`ConfirmInline.css` row `flex-wrap: wrap`,
  buttons `white-space: nowrap`). Measured live: the reported caller is 63 px with both labels on 1 line box, left-aligned
  under a 2-line prompt, and `doc` overflow is 0.
- AC2 (every caller checked at 390 px; no desktop regression): 13 render sites in the executor's tables. At 1280 every
  site's row height is unchanged (25 px) except site 10 (UpsertSourceConfig in the 297 px spine editor pane), which went
  from 55 to 63 px. That is a fix, not a regression. Before the change the row was already broken at desktop: a 3-line
  prompt, "Switch to replace" on 3 lines, and the two buttons NOT sharing a top (before-table `10 | 1280 | 55 | 3 | 3/1 |
  top=false`). After: a 2-line prompt with the pair on one line below it (after-table plus the 10-1280 screenshot). The
  other height changes are all at 390 px and are the intended stack (02: 30 to 48, 03: 60 to 63, 12: 55 to 63, 13: 45 to
  63). Site 13's prompt went from 3 lines beside the pair to 2 lines above it, and its scroll-container overflow went from
  17 to 0 px.
- C1 (13 sites x 390/desktop x light/dark): met. RemovedPanelStackItem cannot be measured at 1280. I confirmed that
  `PanelGrid.tsx` mounts `MobilePanelStack` (the only parent of RemovedPanelStackItem) only below the 768 px container
  breakpoint. Measuring at 767 (its widest mounted width) plus 390 is the correct substitute: it was reached in the
  running app, and no computed-style evidence stood in. The orchestrator already knows the site is unreachable at
  desktop, per its brief.
- C2: `doc` overflow is 0 at every site before and after, and the nearest scroll container was recorded before and
  after. The only scroll-container growth is site 03 (pipelines table) at 390 px, from 426 to 434. That table already
  scrolls sideways inside its own scroll wrapper and the page does not overflow, so this is not a new overflow.
- Spec delta `shared-confirm-inline-layout`: all three scenarios hold.
- Tasks: all checked, and they match the diff. D4 (expander tiling): the RemovedPanelStackItem row has no label and
  never wraps (28 px, both buttons share a top), so leaving its CSS unchanged is correct.
- No scope creep. Every external selector into the row is a descendant selector (`RemovedPanelStackItem.css:14,46,51`,
  the hel2010 spec, and the `.ui-confirm-inline__cancel-btn` querySelector calls), so the new wrapper element breaks
  none of them.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH after `npm ci`:
- `npm run lint`: clean, with zero warnings.
- `npm run format:check`: clean.
- `npm run typecheck`: clean.
- `npm test`: root 134 of 134 suites (1377 tests) and frontend 1207 of 1207 suites (12250 tests), all passing.
- `npm --prefix frontend run build`: OK.

E2E: `e2e/hel2054-confirm-row-narrow.spec.ts` and `e2e/hel2010-source-warning-spacing.spec.ts`, both full files, ran
with 2 workers: 7 passed (1.1 min).

Red verified independently. In the running app at 390 px, I injected an in-browser revert of the fix (row `nowrap`,
wrapper `display: contents`, buttons `white-space: normal`; a DOM style only, no code edit). It reproduced exactly the
before-table numbers for site 01: 55 px, with the prompt, "Save and re-read" and "Back to editing" each on 3 line boxes.
With the revert removed the row returned to 63 px with 1/1 lines. This corroborates red-run.txt: the spec's line-box
measurement detects the defect, so the failure is not only the "missing wrapper" assertion.

Guards verified. In a throwaway detached worktree at HEAD (removed afterwards), each mutation turned exactly 1 of the 11
ConfirmInline tests red:
- removing `flex-wrap: wrap`
- removing `white-space: nowrap`
- removing `flex-shrink: 0`
- replacing the wrapper `<div>` with a fragment

The guards are labelled as GUARD, not layout proof. Code quality: the change is small and tokenised (`--space-2`), and
the comments explain why. No magic values, no dead code, and props and accessible names are unchanged.

### Phase 3: UI Review — PASS
- Running app, lane servers 7486/10393, reported caller (source detail panel, "Save and re-read" / "Back to editing"):
  - 390 px, dark and light: the pair sits left-aligned under the prompt, labels on one line, no sideways scroll.
    Screenshots: ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/eval/01-390-dark.png
    and ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/eval/01-390-light.png
  - 1280 px, light and dark: 25 px on one line, unchanged from before.
  - 768 px: 25 px on one line.
  - Light and dark are at parity. No console errors.
- Executor screenshots reviewed for site 10 at 1280 (a clean stacked pair in the narrow spine pane) and site 13 at 390
  (readable: a 2-line prompt with the pair below it, beside "Refresh source").
- DESIGN.md [mechanical]: only existing tokens are used. The layout is width-driven (intrinsic flex wrap), which is
  consistent with DESIGN.md's rule that phone layout is width-gated. Subjective cohesion is left to the skeptic.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `proposal.md`, `design.md`, `specs/` and `.openspec.yaml` in this change dir are untracked. Only tasks.md,
  files-modified.md and red-run.txt are committed. Make sure the archive/delivery step commits them, or the PR ships a
  change dir without its spec delta.
- Pre-existing, not caused by this diff, a candidate follow-up for the orchestrator:
  - Several callers pass a button-styled `className` to `ConfirmInline`, and that class lands on the ROW `div`:
    `agent-memory-list__clear-all-btn` (`AgentMemoryList.css:14`: fixed `height: var(--control-sm)`, border),
    `dashboard-share-dialog__revoke-btn` and `api-tokens-list-table__revoke-btn`.
  - Now that the row can wrap, the Clear-all row's fixed height would clip a wrapped pair in a container narrower than
    the measured 342 px. It does not wrap at 390 px today.
- Seen in the executor's site-13 screenshot, out of scope: at 390 px the source detail panel header truncates the
  source name to a single character ("h") beside "Edit settings" / "Preview". This is not ConfirmInline. It is a
  candidate for HEL-2051-style triage.
