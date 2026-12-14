## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` → `READY ... branch=task/pipeline-detail-mid-width-contrast-cell/HEL-2119`.
  Reviewed at HEAD `bd4fff4198f59098fc67044ff08a6b73b879df09` (change dir untracked, no code changes yet).
- Ground-truth claims in design.md Context, each checked against the tree:
  - `e2e/support/state-surface-contrast-guard-narrow.ts` is 241 lines; `NARROW_WIDTHS` is exactly 1100 (/home,
    /connectors), 1000 (pipeline-detail, `compactSpine: true`), 768, 390. Correct.
  - `e2e/support/state-surface-contrast-guard-compact-spine.ts` is 56 lines with `seedSecondStep`, `assertCompactSpine`,
    `unselectedTriggerDocId`. Correct. `seedSecondStep` is gated on `compactSpine === true` in `registerNarrowCells`,
    so D2's second seed needs a code change there; the design says so.
  - `LiveOutputColumn.css:39-43`: `@media (hover: hover) { .live-output__toggle:hover { background:
    var(--app-surface-raised) } }`. Correct, and that block is the D5 mutation target.
  - `THREE_COLUMN_MIN_WIDTH = 960` (`useThreeColumnLayout.ts:5`). Correct.
  - HEL-2110 `measurements.md` §1: compact 769..1065, regular+disclosure 1067..1249, column from 1269 (switch in
    1250..1268). The design restates these as claims and has D1 measure them again, as the ticket asks.
- MODIFIED requirement delta: I diffed it against `openspec/specs/state-surface-contrast-guard/spec.md:91-130`. The only
  change is that the first paragraph now names the mid width; every scenario is identical. The ADDED requirement's
  three scenarios (red on the toggle, green, loud layout failure) map one to one onto tasks 2.3, 3.1 and 2.5.
- AC coverage: AC1 (cell in the band, both themes, `gotoAndAwaitAppBoot`) maps to D1, D2 and D4, and tasks 1.1 and 2.1.
  AC2 (red by mutation, green on main) maps to D5, D6 and tasks 2.3, 3.1 and 3.2. AC3 (runtime) maps to D4 and task
  3.3. Driver note "split past ~400 lines" is task 3.4. The "finding" driver note is D6 / C1.
- D3(a) checks `display === "flex"` AND `data-live-layout === "disclosure"`, so it rejects both neighbours: compact
  (grid) and three-column (`column`). D1's margin rule (at least ~40 px from both edges, about 1160) is consistent with
  the HEL-2110 numbers (it gives about 93 px and about 89 px of margin).
- Default disclosure state, read from code: `PipelineSpineLayout.tsx:108`
  `const [outputOpen, setOutputOpen] = useState(false)`. The section is COLLAPSED on load. While it is open,
  `SpineOutputSlot.tsx:21-28` renders `DisclosureOutputHandle`, a `PaneSeparator` (`shared/ui/PaneSeparator.tsx:161,168`:
  `role="separator"`, `tabIndex={0}`). It matches `INTERACTIVE_SELECTOR`'s `[tabindex]:not([tabindex='-1'])`
  (`e2e/support/stateContrastProbe.ts:31-32`) and has a hover rule (`PaneSeparator.css:48-49`). The open state also
  renders the Output body (`LiveOutputColumn.tsx:221-240`). No contrast-guard file clicks the toggle: a grep of e2e for
  `live-output__toggle` / `Resize output pane` / `spine-pane-handle--disclosure` finds only non-guard specs.

### Verdict: REFUTE

### Change Requests

1. **The proposal and the design disagree about the expanded disclosure section, and the open state is still
   unmeasured.** proposal.md "Why" gives this as the motivating risk: "an invisible hover that only appears in that
   combination (for example ... **the disclosure section's own controls at that width**) would ship unseen". The design
   only measures the page as loaded, and the section is collapsed on load (`PipelineSpineLayout.tsx:108`). So the
   disclosure-only open state is never stamped by any cell at any width. That state includes the "Resize output pane"
   handle (`spine-pane-handle--disclosure`, focusable, with its own hover rule) and the toggle in its
   `aria-expanded="true"` state. As planned, the cell cannot catch the class of defect the proposal says it closes.
   Resolve it one of two ways and make proposal, design, tasks and spec agree:
   - (a) Preferred, because it is the gap the proposal names. Add an expanded-disclosure pass to the mid-width cell.
     After the collapsed probe, click the toggle and wait for `.spine-body__live-output--open`. Then re-stamp and probe
     the newly rendered elements as a view, with the same fully-sampled and partition rules. Assert that the
     disclosure pane handle (`.spine-pane-handle--disclosure`) was a measured candidate, as D3(b) does for the toggle.
     State in D3 how stamping and the partition work across the two states. Add a task, and an ADDED-requirement
     clause plus a scenario: an invisible hover on a control that renders only while the disclosure is open fails at
     the mid width. Re-measure the runtime with the extra pass.
   - (b) Remove "the disclosure section's own controls" from proposal.md Why. List "the expanded disclosure state" in
     design Non-Goals with the reason. Have the orchestrator raise a follow-up for it, so the gap is recorded rather
     than silently assumed covered.

### Non-blocking notes

- AC3 says the runtime is "kept small", but the plan only measures and reports it. Consider a stated budget, for
  example "no more than the 1000 cell's ~22 s per cell, plus N s if CR1(a) adds the expanded pass", so the evaluator
  has something to check.
- The toggle-hover red run (D5) also passes at 1000 px. It proves the new cell measures pipeline detail in the
  disclosure layout, but only the layout mutation (task 2.5) proves the regular-row part. Keep both pieces of
  evidence; neither alone is enough.
- D3 leaves the helper's location to the executor. Either choice is fine. The compact-spine helper file's header
  comment describes only the compact cell, so if the new helpers go there, update that comment.
