## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 46d2ba16f6e019f69cf20bb87cd52554d773fa2a against base bd4fff4198f59098fc67044ff08a6b73b879df09 (live-resolved).
Commits: 79540fbad, 46d2ba16f. Changed code: `e2e/state-surface-contrast-guard-narrow-1160.spec.ts` (new, 13 lines),
`e2e/support/state-surface-contrast-guard-disclosure-spine.ts` (new, 132 lines),
`e2e/support/state-surface-contrast-guard-narrow.ts` (241 -> 261 lines). No `frontend/**` or `backend/**` changes.

### Evidence I gathered myself (lane DB helio_hel2119, servers 7551/10458, Playwright 2 workers, nice 19)

- Green, new part alone: 2 passed (light 32.1 s, dark 32.6 s; cold first run after `npm ci`).
- Toggle-hover mutation red (I removed the `@media (hover: hover) { .live-output__toggle:hover ... }` block from
  `LiveOutputColumn.css`, uncommitted, restored with `git checkout`, `git status` clean afterwards): 2 failed, each with
  exactly two failures, `/pipelines/:id@1160 :: button "Output" [live-output__toggle] (#23) (hover)` and
  `/pipelines/:id@1160:output-open :: button "Output" [live-output__toggle] (#1) (hover)`, ratio n/a, nothing else.
  This matches `red-run.txt` (same counts: probed 85, pass 38, fail 2). The committed text says "verbatim" but cuts the
  trailing "— D4a absence, not an unmeasurable backdrop" clause; that does not change what it shows.
- Combined run of the 1160, 1000 and 1100-768 parts: 16 passed (2.0 min). The 1160 cells took 25.7 s each (warm) and
  the 1000 cells 26.9/28.0 s. **The executor's one-off `/home @1100px` failure did not happen** (12.5 s and 12.3 s, both
  passed).
- Lint (repo-wide `npm run lint`), `npm run format:check`, and `tsc --noEmit -p e2e/tsconfig.json`: all clean.
- `node scripts/e2e-shard.mjs plan`: the new file is on the 55 s default weight, as reported.
- The open-state red (`open-red-run.txt`) and layout mutation (`layout-mutation-run.txt`) were taken on the final code
  shape (the Output-slot open pass, 85 probes), and they agree with what I saw on the green and red runs. I did not
  re-run those two.

### Measurement plausibility

The 1066..1262 px band agrees with the code. The compact rows are `@container spine-column (max-width: 226px)`
(`PipelineSpine.rowMenu.css:122`), and the table records 226 px at 1066. The three-column switch is
`THREE_COLUMN_MIN_WIDTH = 960` of `.spine-body` (`useThreeColumnLayout.ts:5`). The layout mutation at 1300 px reports
`column`. My runs confirm that 1160 renders `flex` rows in `disclosure` (the D3(a) assertion passed). The margins are
94 px and 102 px, comfortably more than D1's 40 px minimum. I did not re-probe the exact edges. The margins make edge
precision non-load-bearing.

### Phase 1: Spec Review — FAIL

- AC1 (a cell inside the band, both themes, through `gotoAndAwaitAppBoot`): met. The cell reuses `registerNarrowCells`.
- AC2 (red by mutation, green on main): met and reproduced.
- AC3 (runtime measured and kept small): met. 25.7 s warm against the ~30 s budget. It was 32 s on a cold first run.
- C1 constraint: honoured. There was no pre-existing invisible state, and the cell was not narrowed.
- **Issue: the open pass's scope differs from the spec and design, and the planning artifacts were not updated.**
  - The spec's ADDED requirement (`specs/state-surface-contrast-guard/spec.md:12`) says the cell measures the open
    state "as a further complete pass, with the same coverage rule". The coverage rule is "every visible, enabled
    interactive element in a narrow cell's rendered document SHALL be covered".
  - Design D3b (`design.md:62`) allowed only one reduction: a `main`-only pass, with its effect on the partition
    guarantee stated.
  - The final code scopes the open pass to `.spine-body__live-output` and partitions over that slot only
    (`state-surface-contrast-guard-disclosure-spine.ts:104-131`).
  - The choice is justified by runtime: 37 s per cell for the `main` pass against 25 s, and `main` alone also exceeded
    `MAX_ELEMENTS_PER_VIEW`. Its premise holds today: `outputOpen` (`PipelineSpineLayout.tsx:108`) only feeds
    `SpineOutputSlot` (line 373), and my run shows 40 elements outside the slot both before and after opening (doc ids
    0..39 outside, then toggle 40 as loaded, and handle 40 and toggle 41 when open).
  - The problem is that the premise is only asserted in a comment, not checked. The spec text still promises a
    complete pass, and design.md still describes the `main`-only option. A future open-only control outside the slot
    would pass silently. That is the vacuous-pass shape the guard's partition design exists to prevent.

### Phase 2: Code Review — FAIL

- Gates: clean (see above).
- File sizes: all under ~400 lines.
- DRY/modularity: good. It reuses `stampDocument`, `probeView`, `collectCandidates`, `assertPartitioned` and
  `seedSecondStep`. The new helper file keeps the narrow file small.
- Readiness: the open pass waits on real signals (`aria-expanded`, the `--open` class, the "No Output yet" hint and the
  handle) before the 200 ms settle. This matches the existing narrow-cell convention.
- **Issue (stale comment, `e2e/support/state-surface-contrast-guard-narrow.ts:53`):** the header says the cell "opens
  the disclosure and measures `main` again". The code measures only the Output slot.
- **Issue (unenforced premise):** see Phase 1. The fix is cheap and belongs in the code.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. The change is e2e guard code
plus a change-dir spec delta. The UI itself was exercised through the guard runs above, with no console-error or layout
failures.

### Overall: FAIL

### Change Requests

1. **Enforce the open pass's "only the Output slot changes" premise** in
   `e2e/support/state-surface-contrast-guard-disclosure-spine.ts` `probeOpenDisclosure`:
   - Pass in the as-loaded `totalStamped` (from `state-surface-contrast-guard-narrow.ts:134`) and the as-loaded count of
     stamped elements inside `.spine-body__live-output`. Count that before the stamps are cleared, or compute it in the
     narrow file right after the as-loaded `assertPartitioned`.
   - After the second `stampDocument`, assert that the open state's stamped count outside the slot
     (`secondTotal - slotStamped`) equals the as-loaded count outside it. The failure message should name both counts
     and say that an element outside the Output slot appeared or vanished on opening, so the slot-scoped open pass no
     longer covers it.
   - Optional but better: instead of comparing counts, compare a cheap identity list of the out-of-slot elements (tag,
     first class, aria-label) before and after.
   - This makes the slot scoping a checked fact rather than a comment.
2. **Align the planning artifacts with the final open-pass scope:**
   - Update `design.md` D3b (around line 62) to record the final decision: the open pass is scoped to the Output slot
     and partitioned over it, with the out-of-slot invariant from CR1. State the runtime reason (37 s vs 25 s, and
     `main` over `MAX_ELEMENTS_PER_VIEW`) and the effect on the partition guarantee.
   - Update the ADDED requirement in `specs/state-surface-contrast-guard/spec.md` (line 12, "as a further complete
     pass, with the same coverage rule") so it matches. For example: the cell measures the opened Output section as a
     further pass in which every interactive element of that section is covered, and it SHALL fail if opening the
     disclosure changed the interactive elements outside that section.
3. **Fix the stale header comment** at `e2e/support/state-surface-contrast-guard-narrow.ts:53`: replace "measures
   `main` again" with "measures the opened Output section (`.spine-body__live-output`) again".

After CR1, re-run the new part green (both themes) and take one mutation red that proves the invariant can fail. For
example, temporarily render an extra focusable element outside the slot only while `outputOpen` is true, or temporarily
change the expected count. Save the result in the change dir. Keep `red-run.txt` and `open-red-run.txt` valid: if the
cell code changes the failure text, re-take them.

### Non-blocking Suggestions

- `red-run.txt` says "Failure text verbatim" but cuts the "— D4a absence, not an unmeasurable backdrop" suffix. Either
  paste the real line or drop the word "verbatim".
- `measurements.md` §4: add that a cold first run (fresh `npm ci` / Vite compile) measured about 32 s per cell. The
  ~25 s figure is warm.
- On a failure in the open pass, `assertPartitioned`'s leftover listing queries the whole document, so the message
  could also list out-of-slot elements. This is harmless, because the short-circuit compares against the slot count.
