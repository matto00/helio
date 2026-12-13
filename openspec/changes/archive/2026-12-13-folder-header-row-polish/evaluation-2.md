## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD acefc84a5f2773a14a74de82ec3f89cd65cad6f3 (base 138367ac5, resolved live). Cycle-2 delta from 02178edd6:
`e2e/hel2107-folder-header-heights.spec.ts`, `design.md`, `measurements.md`, and the committed `evaluation-1.md`. The
`frontend/` tree is byte-identical to 02178edd6 (`git diff --quiet 02178edd6 HEAD -- frontend`).

### Phase 1: Spec Review — PASS

Cycle-1 change requests:
1. Mutation record: fixed. The first bullet now names the mutation whose output it quotes (main's pin rule plus the
   sources override), says that restoring the sources override alone is now a no-op, and says that a uniform
   shared-padding change is caught only by `FolderedTableBodies.css.test.ts`. The quoted failures (`sources=45
   pipelines=36.5 connectors=36.5` and `61/52.5/52.5`, 4 failed / 6 passed) match the committed red run on main's CSS,
   which is the same CSS. That makes the record self-consistent.
2. design.md Decision 2 and measurements.md Cause/Decision: fixed. They state the final rule, mark the pre-fix rule,
   and give the reason the hook was dropped (`check:tokens` refuses a `var()` of an undefined property). I checked
   that reason: `scripts/check-tokens.mjs:141` errors on `references undefined token`, and `check:tokens` passes on
   HEAD.
3. Side effects: fixed. It now names 02178edd6 and the evaluator's 85/85 run, and the CSS is unchanged since then.

Every AC and constraint C1 is still met, as found in cycle 1. There is no scope creep.

### Phase 2: Code Review — PASS

- Change Requests 4 and 5 are fixed: the unused `other` and `void other;` are gone, and the visibility wait now uses
  the single `main tbody[aria-label^='Folder'] tr.folder-table__header-row` selector, the same one the measurement uses.
- Gates on HEAD, re-run by me: `npm run lint` exit 0, `npm run format:check` exit 0, `node scripts/check-tokens.mjs` OK.
- Not re-run, with reason: jest, typecheck and the frontend build. The frontend tree is unchanged since 02178edd6, where
  all three passed in my cycle-1 run (root 1373 tests and frontend 12179 tests passed; the build passed).
- Playwright: `e2e/hel2107-folder-header-heights.spec.ts`, the only spec file that changed, was re-run on HEAD with 2
  workers, the lane DB and dev server 7539: 10 passed, 0 failed (44.6 s). The measurements are identical to cycle 1.
  Log: `/home/matt/Development/helio/.concertino/scratch/HEL-2107/eval2-e2e.txt`. The neighbour geometry specs were not
  re-run because their inputs (the CSS and those spec files) are unchanged since the cycle-1 85/85 run.

### Phase 3: UI Review — PASS

There is no UI-affecting change since cycle 1 (identical `frontend/` tree), so the cycle-1 checks still hold: both
themes at 1280 and 390, the phone sheet in light and dark, and no console errors. The guard re-run above re-measured
every height and alignment value on the running app.

### Overall: PASS

### Non-blocking Suggestions

- `design.md` Decision 2's edited line runs past the file's usual ~120-column wrap. This is cosmetic: Prettier accepts it.
- As noted in cycle 1, the Unfiled group header in the tables is 2 px shorter than a folder header (no actions trigger).
  It is the same on all three tables and on main, so it is out of scope.

Servers: started by me for the guard run (node 3615318, java 3615055) and stopped with `stop-servers.sh`; ports
7539/10446 are free. The run's own teardown removed its e2e users.
