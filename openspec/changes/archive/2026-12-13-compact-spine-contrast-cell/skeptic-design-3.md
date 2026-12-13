## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)
- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/compact-spine-contrast-cell/HEL-2110`. I read the
  lane constraints file. HEAD is 46ddf154f4ecba1d2628dc8e3ee5536164bf8e95. The only uncommitted changes are e2e files
  and the change dir. They are not under review at this gate.
- I read ticket.md, proposal.md, design.md (D1-D6), tasks.md (with Standing Constraint C1),
  specs/state-surface-contrast-guard/spec.md, measurements.md, workflow-state.md and skeptic-design-2.md.
- **The D6 premise holds in source.** `LiveOutputColumn.css:18-38` gives `.live-output__toggle` `background: none` and
  `padding: var(--space-1) 0`, plus a `:focus-visible` rule. It has no `:hover` rule. `LiveOutputColumn.tsx:181-199`
  renders the `<button>` only when `layout === "disclosure"`; otherwise it renders a plain `<span>`. measurements.md
  shows 769..1249 px is `disclosure` and 1269+ is `column`. The existing cells are 1440 (column), 1100 (/home and
  /connectors only) and 768/390 (phone shell). So no earlier cell rendered this button. The finding is real and
  pre-existing. It is not a cell artifact.
- **Fixing it in this PR is justified.** HEL-2099's archived proposal (`archive/2026-12-12-contrast-guard-hovered-ancestors/proposal.md`
  Impact) lists "any app stylesheet whose hover the corrected guard fails". The lane's Fix-in-PR rule says the same.
  Narrowing or excluding the cell would hide a real defect, so rejecting that option (D6, C1) is right.
- **The rung guidance is sound for this control.** DESIGN.md:172-185 (and A.2) says the rung depends on the real
  backdrop and that the rendered guard is the arbiter. In disclosure layout, `.spine-body__live-output` and its scroller
  (`PipelineSpineLayout.css:156-180`) paint no background. The real backdrop is therefore a page layer further up,
  which is why it is left to measurement and not hard-coded. That matches the documented method.
  - The design asks for padding plus a negative margin. That is needed: the toggle has zero inline padding, so a fill
    would butt against the chevron and the label.
  - The sibling `OutputSchemaDisclosure.css:26-31` hover changes only colour and border. Copying that pattern would
    fail the guard, which measures the hover background. A fill is the correct choice here.
- **Red-first is addressed (C12).** Task 2.4 commits `toggle-red-run.txt` before any CSS edit. It also adds a
  toggle-only mutation run. See CR2 for an ordering ambiguity.
- **The ACs are still covered.** Cell in both themes: D2/D3, 2.1. Red with the HEL-2099 hunk reverted: D5, 2.2, now
  taken after the toggle fix so the trigger is the only failure. Green: 3.1. Cost: D4, 3.3. HEL-2112 is still excluded.

### Verdict: REFUTE

### Change Requests
1. **proposal.md contradicts D6, and the "green on main" wording is no longer accurate.** Impact still says "e2e only
   ... No application code changes", and What Changes does not mention the toggle fix. Make these edits:
   - Update both sections to name `frontend/src/features/pipelines/ui/liveOutput/LiveOutputColumn.css`, the Output
     disclosure toggle's hover, and possibly DESIGN.md.
   - Add a catch-all line like HEL-2099's: "any app stylesheet whose hover the new cell fails".
   - State that the PR now touches `frontend/**`, so the final gate includes a DESIGN.md visual judgment in both themes.
   - State that the cell fails on today's main because of the toggle defect. The ticket's "green on main" is met as
     "green on the branch as merged", which is the spec scenario "The unmutated application passes the compact-spine
     cell".
   - Fix the inconsistency between Non-Goals ("any application CSS change OTHER than D6") and the proposal.
2. **tasks.md ordering is ambiguous.** As listed, 2.2 (commit `red-run.txt` with the hunk reverted) comes before 2.4,
   so `red-run.txt` would include the toggle failure. Task 2.4 then says to "repeat 2.2", which overwrites a committed
   red artifact. Fix it by either:
   - moving 2.4 ahead of 2.2/2.3 (toggle red, toggle fix, toggle mutation, then the HEL-2099 red run), or
   - stating explicitly that 2.2 runs only after the 2.4 fix and that only that run's `red-run.txt` is committed.

   Make 2.2's Verify read "fails on the HEL-2099 trigger and nothing else", to match D6.
3. **The spec delta has no scenario for the newly fixed control.** The ADDED requirement only implies the toggle fix
   through "The unmutated application passes". The existing narrow requirement already has per-control "a mouse user
   can see" scenarios, and task 2.4 produces `toggle-mutation-run.txt`, which proves a behavior nothing in the spec
   names. Add a scenario to "The guard measures the pipeline detail's compact spine layout". For example:
   - WHEN the pipeline detail's collapsed Output disclosure toggle has its hover background set equal to its backdrop
   - THEN the compact-spine cell fails in at least one theme, naming that toggle

   Optionally add a positive "shows a hover a mouse user can see in both themes" scenario. Do not add a delta to
   `pipeline-detail-spine-layout`; the contrast-guard capability is the right home.

### Non-blocking notes
- D6 should tell the executor to record in measurements.md the backdrop the guard reports for the toggle and the rung
  chosen, in both themes, so the DESIGN.md table lookup can be audited.
- Keep the toggle's focus ring and its vertical rhythm unchanged. The final gate will compare the collapsed Output row
  with its open state and with the 1440 column eyebrow.
- C1 has no upper bound on scope. If the cell surfaces a failure in an area another ticket owns (for example HEL-2112's
  surface, or the deferred glass bottom-nav hover), escalate (C6). Do not grow the PR unboundedly.
- The empty Standing Constraints note from round 2 is resolved (C1 fills it).
