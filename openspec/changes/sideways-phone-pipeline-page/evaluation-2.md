## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: 5c0dd64cef1304767756546164859180ef0ebf4a. Since evaluation-1 (d99e4eec6) the only product change is one rule in
`PipelineMobile.sideways.css`; the rest of evaluation-1 still stands.

### Phase 1: Spec Review — PASS

Issues: none.

- The upright box files were measured again with the new rule (files rewritten after the change). I compared them with `cmp`: all 36 upright files and
  the three 844x390 files are identical to main; only the 27 sideways files differ. The new measurements equal `evidence/measured-after.txt`,
  which is why that file and `upright-comparison.txt` have no diff.
- design.md now records that a notice of two or more lines can still cover part of a focused row.

### Phase 2: Code Review — PASS

Issues: none.

- Gates lint, format, test (1451 root and 14689 frontend tests) and build: REUSED on this commit, `exit status: 0` in each log.
- The rule is inside the sideways media block, applies only while a notice is shown, and uses tokens. The executor's reading of the running page: 54px
  with the notice (46px high, 8px margin), `auto` without it.

### Phase 3: UI Review — PASS

Issues: none.

- **Change request 1 is fixed.** Shift+Tab from Discard at 667x375 with the pinned notice, my own run on this commit: all 14 controls are fully
  visible. "Run to update" went from 0 of 28 px to 28 of 28, the step rows from 14 or 20 of 60 px to 60 of 60.
  Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/evaluator/probe2/run-r2.log`.
- **Nothing else moved.** I ran my whole first-round walk again: forward Tab, both menus, the step sheet while scrolled, the long error notice, turning
  the phone, and 1440, 1100 and 768 px all behave as before. The console messages are the same three as in evaluation-1.
  Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2310/evidence/.concertino/scratch/HEL-2310/evaluator/probe/run2.log`.
  (Its last three "REV" lines count header controls above the unpinned notice as "hidden"; that is my probe's formula. All three are visible.)
- The executor's rerun of the browser test is green in 6.2 s.

### Overall: PASS

### Non-blocking Suggestions

None.
