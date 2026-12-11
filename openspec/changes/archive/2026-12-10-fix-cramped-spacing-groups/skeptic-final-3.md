## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD 32bfc42c0153ec92819ba5d95c00b323c94f6a4b (a merge of origin/main 595f6804e into 6aa9d1852). The base was
resolved live with `resolve-review-base.sh` (exit 0), giving 595f6804e064a347b4f156887bf319a86d96b84d. Since round 2
(50f58e8bf) the branch changed one frontend file: `AddSourceModal.css`, the `--between` rule (6aa9d1852). The spec
changed in `hel2034-button-groups.spec.ts`, which gained a 390 px case (21fcd7eb8). The token-audit baseline line
numbers moved too.

### What I verified (with evidence)

**Round-2 CR 1 is fixed, and the red is real.**
- The new rule is `.add-source-modal__actions--between { justify-content: flex-start }` plus `> :last-child { margin-left: auto }`.
  `--between` has only one consumer, `SqlTab.tsx:219`, and its last child is the Create button.
- `red-run-2.txt` records the new 390 px assertion failing on 50f58e8bf: Create's right edge was measured at 167
  where the fields' right edge is 350.
- I reproduced the red myself in the running app at 390 px. I injected the old rule (`space-between`, last-child margin
  0) and Create moved to 40–167. With the rule removed it went back to 223–350, matching the fields at 40/350.
- The spec run below asserts the fixed geometry at both widths and in both themes:
  - 1280: Infer at 391 = field left, Create ends at 889 = field right.
  - 390: Infer at 40, Create at 223–350.

**Gates, run fresh on the merged head.** Lane servers ran on 7466/10373 with `helio_hel2034`, after `npm ci`.
- Specs: the four `e2e/hel2034-*.spec.ts` files and `e2e/hel2010-source-warning-spacing.spec.ts`, 2 workers. Result:
  **17 passed (3.4m)**, and the harness deleted its 17 users.
  - My first attempt failed 17/17 on `ECONNREFUSED :5173`, because I had not exported `DEV_PORT`. That was my own
    invocation error. I re-ran with the lane ports and every test passed.
- Measurements logged by the specs:
  - Lanes, desktop: label and row at 349 vs the line at 341; depth 2 at 378 vs lines [370, 341].
  - Lanes, phone: 45 vs 37; depth 2 at 78 vs [70, 37].
  - Toolbar: all buttons 32 px, gaps [8, 8, 8], Schema → Rows 12.
  - Panel header: 4 × 24 px, all 9999px radius, equal borders in light and dark.
  - Modal rhythm: [16, 16, 8] for all 7 source types at both viewports and in both themes.
  - Dataset action cell: `table-cell`, centred on the input.
  - HEL-2010: TLS 8/8, confirm row 12, host → port 16, role hint → Query 16.
- `npm run lint` exit 0. `npm run typecheck` exit 0. Prettier `--check` on every changed frontend/e2e file: clean.
- Jest (`features/sources/ui|tokenAuditSweep|pipelines/ui/spine|pipelines/ui/mobile|panels/ui/grid|Modal.css`,
  3 workers): **126 suites, 946 tests passed**.

**The HEL-2032 merge does not conflict with this change.**
- The only file both sides touched is `e2e/hel2010-source-warning-spacing.spec.ts`. HEL-2032 added `test.slow()` at
  about line 248, in the confirm-row test. HEL-2034 changed the host → port assertion and its comment at lines 330 and
  338. The hunks are disjoint, and the merged file carries both changes.
- HEL-2032's other changes touch nothing this change does: `RefinementChatDrawer.css`, `RefinementDialog.css`, two
  CSS tests, and DESIGN.md text about drawer and backdrop motion.
- The hel2010 spec passes on the merged head (6/6 above).

**Every add-source footer, at 390 px, in the running app** (my own throwaway user `9b7417fa-02fe-40bf-9499-8ecaab19de01`,
since deleted by exact id and email through `deleteUsersAndFolders`/`buildUserDeleteSql`; a count afterwards returns 0).
Fields span 40–350 in every case:
- REST and CSV footer: Cancel 120–200, Preview schema 208–350.
- Manual: Cancel 127–207, Next 215–350.
- Text, PDF and Image: Cancel 136–215, Create 223–350.
- SQL: Infer 40–161 and Test 169–308 on the first line; Create 223–350 on the second line.
- Every primary action ends at the trailing edge, and every button is 32 px tall.

**Visual judgment, running app:**
- SQL at 390, light: the row wraps cleanly and Create is flush right. ref
  `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic3-sql-actions-390-light.png`
- SQL at 390, dark, TLS off: the warning, role note, Query and actions all read evenly. ref
  `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic3-sql-actions-390-dark-tlsoff.png`
- SQL at 1280, dark: Infer/Test flush left and Create flush right with the fields. ref
  `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic3-sql-actions-1280-dark.png`

**Before/after evidence.** I opened these images in `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/`:
- `before-5-sql-actions-phone-dark.png` shows base (`flex-end`): Infer/Test right-aligned, Create on the second line.
- `after-5-sql-actions-phone-dark.png` and `after-5-sql-actions-phone-light.png`: Infer/Test at the leading edge,
  Create at the trailing edge.
- `before-1-steps-desktop-light.png` shows lane labels and the selected depth-2 row sitting on the ancestor lines.
  `after-1-steps-desktop-dark.png` shows them clear of the lines.
- `after-1-steps-list-phone-light.png` shows the selected depth-2 row and its labels clear of both lines.
- The other before/after pairs were opened and confirmed in round 2. Since then their frontend code has not changed;
  the merge touched none of it.

**Residue.** `git status --short` is empty. Servers were stopped (`STOPPED ports=7466,10373`). The browser was left with
no dialog open and the theme reset to light.

None of these conclusions depends on mtime ordering. All of them rest on measured `getBoundingClientRect` values,
diffs and image content.

### Verdict: CONFIRM

### Non-blocking notes
- Between 431 and about 480 px, the SQL action row does not wrap (the wrap breakpoint is 430 px). The three buttons
  shrink to about 110 px and their labels break onto two lines inside the 32 px height. ref
  `/home/matt/Development/helio/.concertino/runs/HEL-2034/evidence/.concertino/scratch/HEL-2034/skeptic3-sql-actions-440-dark.png`.
  This predates this change. With the base `justify-content: flex-end` injected at 440 px, the geometry was identical
  (Infer 40–149, Test 157–276, Create 284–400). The fix would be a wider breakpoint or `white-space: nowrap` in
  `SqlTab.css`. Worth listing on the PR with the other sibling findings.
- Carried over from round 2: a depth-2 step title truncates sooner in the default desktop pane. design.md already
  carries the PR note.
