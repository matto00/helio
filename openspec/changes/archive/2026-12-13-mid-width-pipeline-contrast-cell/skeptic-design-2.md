## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` → `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver
  branch=task/pipeline-detail-mid-width-contrast-cell/HEL-2119`. Reviewed at HEAD
  `bd4fff4198f59098fc67044ff08a6b73b879df09`. The change dir is untracked, and there are no code changes yet.
- **Round-1 CR1 (the expanded disclosure state was unmeasured) is resolved with option (a). All four artifacts agree.**
  - proposal.md "What Changes" adds the open-state pass.
  - design.md adds D3b and the D5 "Open-state red" bullet.
  - tasks.md adds task 2.3b.
  - The spec's ADDED requirement adds an open-pass clause and the scenario "An invisible hover on a control that renders
    only while the disclosure is open fails".
  - The proposal's motivating risk ("the disclosure section's own controls") is now covered by a planned measurement.
- **Ground truth behind D3b, checked against the tree:**
  - `PipelineSpineLayout.tsx:108` sets `useState(false)`, so the section is collapsed on load.
  - `SpineOutputSlot.tsx:26` applies `spine-body__live-output--open` only while open, which makes it a real wait signal.
  - `SpinePaneHandles.tsx:61-72`: `DisclosureOutputHandle` carries the class `spine-pane-handle--disclosure` and the
    label "Resize output pane", and renders only while the section is open.
  - `PipelineSpineLayout.tsx:251`: `data-live-layout` is `column` or `disclosure`.
- **The open-state mutation can actually be detected.**
  - `PaneSeparator.css` draws the handle's hover as a hairline on the `::after` pseudo-element:
    `.pane-separator:hover::after { background: var(--app-border-strong) }` under `@media (hover: hover)`. That rule is
    shared by every pane separator, and D5 already says to scope the mutation to `.spine-pane-handle--disclosure`.
  - `backdrop.ts` `readSnapshot` reads `::after` `backgroundColor`, and `probe.ts` counts an `::after` change as a
    background change.
  - So a scoped mutation is caught either way:
    - It paints the backdrop colour: the ratio is about 1.0, which fails.
    - It removes the change entirely: `classifyState` D4a returns "nothing changed" → `fail` for hover
      (`stateContrast.mjs:214-218`).
  - The planned red run is therefore achievable and attributable.
- **Re-stamping works.** `stampDocument` (`partition.ts:23-41`) gives fresh ids 0..n-1 to the currently visible,
  enabled set. `assertPartitioned` compares id-set sizes against that stamp's total. A second stamp plus a second
  partition round therefore works without cross-state bookkeeping, as D3b says.
  - Stale attributes stay on elements that become hidden. They are harmless, because `collectCandidates` only reads
    visible elements.
- **D3 layout assertion.** It requires `display: flex` AND `disclosure`. That rejects both neighbouring layouts: compact
  (`grid`, `state-surface-contrast-guard-compact-spine.ts:46`) and three-column (`column`).
- **D2.** `seedSecondStep` is gated on `compactSpine === true` in `registerNarrowCells`
  (`state-surface-contrast-guard-narrow.ts:105`). Task 2.1 covers the needed gate change.
- **Fully-sampled rule.** The narrow cell already asserts every narrow view is fully sampled (`MAX_ELEMENTS_PER_VIEW` =
  24, `constants.ts:56`; the `fullySampled` helper in the narrow file). D3b applies the same rule to the open pass, so a
  coverage-only (unprobed) pass cannot happen.
- **D4 part-file shape** matches `e2e/state-surface-contrast-guard-narrow-1000.spec.ts`.
- **MODIFIED requirement.** I extracted the "narrow layouts" requirement from `openspec/specs/state-surface-contrast-guard/spec.md:91`
  and diffed it against the delta (scratch: `.concertino/scratch/HEL-2119/{main,delta}-req.txt`). Only the first
  paragraph changes, adding the mid width. Every scenario is identical. The compact-spine requirement it cites exists
  (`spec.md:199`).
- **AC coverage:**

  | AC | Covered by |
  |---|---|
  | AC1: width inside 1066-1249 px, re-measured, both themes, `gotoAndAwaitAppBoot` | D1, D2, D4; tasks 1.1, 2.1 |
  | AC2: red by mutation, green on main | D5, D6; tasks 2.3, 2.3b, 2.5, 3.1, 3.2 |
  | AC3: runtime measured and kept small | D3b budget (~30 s per cell, with a stated reduction path), D4; task 3.3 |

  The ~400-line split note is task 3.4. The findings note is D6 / C1. There is no scope drift beyond the ticket: the
  open-state pass measures the same page at the same width, and it is the gap the proposal names.
- **Placeholders and contradictions.** I found no TODO, TBD or deferred blocking decisions. The two executor choices
  (where the helpers go; a full or a `main`-only open pass) are bounded, and each must be stated in the report.

### Verdict: CONFIRM

### Non-blocking notes

1. **Red-evidence ordering.** Task 2.3's toggle red run may be taken before 2.3b adds the open pass ("if not already
   part of 2.1"). Then the `red-run.txt` committed in 2.4 would record an earlier version of the cell. Prefer building
   the open pass in 2.1, or re-take `red-run.txt` on the final cell code before committing.
2. **The open `main` view may pass 24 elements.** With the Output body expanded, `main` may exceed
   `MAX_ELEMENTS_PER_VIEW`, and the fully-sampled assertion will then fail. The narrow file's own rule applies: split
   the view (for example, `.spine-body__live-output` as its own `:output-open` view, with `main` excluding it). Never
   raise the cap.
3. **Runtime budget.** Re-probing the unchanged chrome and rail in the open pass roughly doubles the probe time, so the
   ~30 s budget looks tight. The `main`-only open pass is the obvious reduction, since opening the disclosure does not
   change chrome or rail. The `main`-only partition is then complete for everything that changed.
4. **No precedent exists.** D3b says "follow any existing multi-state precedent in routes.ts". There is none: no guard
   file calls `stampDocument` twice or clicks to open a state. The executor is setting the pattern, so it should comment
   it.
5. **Readiness signal.** D3b says to wait for the opened body's content "on a real readiness signal". The executor
   should name the signal used. The 1440 pipeline-detail cell has no Output-body readiness wait either, so a
   late-rendering body control would go unstamped silently in both cells.
6. **Small factual slip.** D1 gives the 1100-768 part's weight as 161 s. `e2e/shard-weights.tsv:262` says 176 s. The
   rejection still holds.
