## Skeptic Report — design gate (round 4, skeptic-design-4.md)

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/compact-spine-contrast-cell/HEL-2110`. I read the lane
  constraints file. HEAD is 46ddf154f4ecba1d2628dc8e3ee5536164bf8e95. The uncommitted changes are e2e files and the
  change dir only; they are not under review here.
- I read ticket.md, proposal.md, design.md (D1-D6), tasks.md (with Standing Constraint C1),
  specs/state-surface-contrast-guard/spec.md, measurements.md, workflow-state.md and skeptic-design-3.md.
- **Ground truth re-checked.**
  - `LiveOutputColumn.css:23-38`: `.live-output__toggle` has `background: none` and `padding: var(--space-1) 0`. It has a
    `:focus-visible` rule and no `:hover` rule (`grep hover` finds nothing). The D6 premise holds.
  - `THREE_COLUMN_MIN_WIDTH = 960` is at `useThreeColumnLayout.ts:5`.
  - The compact query `@container spine-column (max-width: 226px)` is at `PipelineSpine.rowMenu.css:122,286`.
  - The narrow support file is 238 lines, so it is under the ~400-line split rule.
- **Round-3 CR1 is resolved.** proposal.md What Changes and Impact now do all of the following:
  - name `LiveOutputColumn.css` and the toggle hover;
  - include the catch-all "any app stylesheet whose hover the new cell fails" and a possible DESIGN.md note;
  - state that the PR touches `frontend/**`, so the final gate includes a DESIGN.md visual judgment in both themes;
  - say the cell fails on today's main, so "green on main" is met as "green on the branch as merged", tied to the
    named spec scenario.

  The "No application code changes" contradiction is gone and matches the D6 carve-out in Non-Goals.
- **Round-3 CR2 is resolved.** The tasks now run in order: 2.2 commits the toggle red run before any CSS change (C12),
  2.3 fixes the toggle, 2.4 runs the toggle-only mutation, then 2.5 runs the HEL-2099 red run ("fails on the HEL-2099
  trigger ... and nothing else"). No committed artifact is overwritten. D6 states the same order.
- **Round-3 CR3 is resolved.** The ADDED requirement now has both a negative scenario for the toggle (hover equal to
  its backdrop fails, naming the toggle) and a positive "shows a hover a mouse user can see" scenario. Task 2.4's
  mutation, which removes the fix back to `background: none`, puts the hover equal to the backdrop, so it exercises
  that negative scenario.
- **The round-3 non-blocking notes are folded into D6.** It now covers recording the backdrop and rung per theme in
  measurements.md, keeping the focus ring and vertical rhythm, and escalating findings on surfaces other tickets own
  (HEL-2112, glass bottom-nav) instead of folding them in.
- **AC coverage.**
  - Cell in both themes: D2/D3, task 2.1.
  - Red with only the HEL-2099 hunk reverted: D5, task 2.5.
  - Green: task 3.1, with the documented "branch as merged" interpretation.
  - Runtime and shard weights: D4, task 3.3.
  - The width is measured, not assumed: measurements.md finds one compact interval of 769..1065 px. 1000 px has a
    65 px margin to the upper edge and is well clear of the three-column switch. 1100 is not compact, so D4's new
    part file is required.
  - The single-step seed has no unselected row. measurements.md section 3 records this, and D3 seeds a second step for
    this cell only.
- **No placeholders, contradictions or scope drift found.** HEL-2112 stays excluded. C1 is bounded by the D6
  escalation clause.

### Verdict: CONFIRM

### Non-blocking notes
- D5's prose still lists "Red ... Green" without restating the D6 ordering. tasks.md and D6 are explicit, so this is
  not ambiguous in practice.
- Task 2.2 commits a deliberately failing e2e guard. The pre-commit hook does not run e2e, so the commit should
  succeed. If a hook refuses it, C12's ".txt evidence kept and stated" fallback applies.
- For the final gate: judge the toggle's hover fill against its measured backdrop in both themes. Check that the
  negative-margin and padding do not move the label at rest, and compare it with the 1440 column eyebrow and the
  open state.
