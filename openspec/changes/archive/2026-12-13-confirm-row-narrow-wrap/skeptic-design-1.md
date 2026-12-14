## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD dfe26be6305ce4c8b41af30a3d71410ac7f0234d (change dir untracked on top of it).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=.../scratch/driver branch=bug/confirm-row-narrow-wrap/HEL-2054`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/shared-confirm-inline-layout/spec.md, lane-constraints.md.
- Component premise holds: `frontend/src/shared/ui/ConfirmInline.css:6-10` is `display: inline-flex; align-items:
  center; gap: var(--space-2)` with no `flex-wrap` and no `white-space` on either button; the label span and both
  buttons are direct flex children (`ConfirmInline.tsx` render). Squeezing is the expected failure mode.
- Caller count holds: `grep -rln ConfirmInline frontend/src --include=*.tsx` (excluding tests and the component) lists
  exactly the 12 callers in ticket.md (ConnectorRow, DashboardShareDialog, RemovedPanelStackItem, PipelinesPage,
  UpsertSourceConfig, AgentMemoryList, ApiTokensSection, DatasetRowGrid, DatasetSchemaEditor, EditSourceSettings,
  EmptySchemaAffordance, SourcesPage). AgentMemoryList renders it twice (toolbar "Clear all" with a label, per-row
  without one).
- An inner actions wrapper is safe for existing selectors: every external selector into the row is a descendant
  selector (`RemovedPanelStackItem.css:14,46,51` `.ui-confirm-inline button`; `RemovedPanelStackItem.test.tsx:70,73`;
  `DatasetSchemaEditor.tsx:138` and `useDatasetRowGridDerived.ts:123` `.querySelector(".ui-confirm-inline__cancel-btn")`;
  `e2e/hel2010-source-warning-spacing.spec.ts:136` `.edit-source-settings .ui-confirm-inline`). No child combinator
  (`>`) targets the buttons, so wrapping them does not break a caller.
- Table callers: `AgentMemoryList.css:87-91` and `ApiTokensSection.css:184-191` already set `white-space: nowrap` on
  the actions cell, so adding `nowrap` to the buttons does not newly widen those tables.
- RemovedPanelStackItem (D4): it renders ConfirmInline with NO `label` (`RemovedPanelStackItem.tsx:40-47`), in a
  column with `gap: var(--space-4)` and 44 px strip expanders under the touch gate. With the pair kept together, the
  two buttons always sit side by side, so the only vertical neighbours stay the 16 px-gapped sibling rows. D4's
  concern is valid and its check is adequate, PROVIDED the pair wrapper is mandatory (see CR 1).
- DESIGN.md width-gate rule (`DESIGN.md:401-405`, `:1660`): "phone-shaped LAYOUT (stacking a row, hiding desktop
  chrome, going full-bleed) stays width-gated". The rule's contrast is width vs input device (pointer: coarse); it
  explicitly names "stacking a row". Container-intrinsic flex wrapping is gated on available width, so the D1 choice
  is consistent with the rule. D1's stated rationale ("that rule is about shell layout") misreads the text (CR 4),
  but the decision itself is sound and I endorse it over a viewport breakpoint.
- hel2010 e2e: asserts a 12 px gap from the confirm row / actions to the warning below at 390 px too
  (`hel2010-source-warning-spacing.spec.ts:135-175`); a taller stacked row does not change a sibling gap, so the plan
  to re-run it (task 3.1) is adequate.

### Verdict: REFUTE

The direction (intrinsic flex-wrap + nowrap labels, fixed in the shared stylesheet, measured per caller, red-first
e2e) is right. The artifacts have a spec/design contradiction and evidence gaps that would let the binding spec's
second scenario and AC2/AC3 pass without being shown. All fixes are artifact edits.

### Change Requests

1. **Make the actions wrapper mandatory (spec/design contradiction).** spec.md requires the buttons to "move together
   onto their own line"; design.md D1 says the executor "may" add `ui-confirm-inline__actions`. Plain `flex-wrap` on
   the existing three children can place Confirm beside the prompt and Cancel alone below it, which violates the SHALL.
   Change D1 and tasks.md 2.1 to require the wrapper (or name a concrete alternative mechanism that guarantees the
   pair moves as one). State the wrapper's own wrap behaviour (`flex-wrap: nowrap` or not).
2. **Resolve the overflow fallback against the wrapper.** design.md Risks says a too-wide label may wrap "only when the
   button is alone on its line (`max-width: 100%` + `white-space: normal`)". With a non-wrapping pair wrapper a button
   is never alone on a line, so that fallback can never fire. Either drop it (with the measured pair width at 390 px
   for the longest pair, e.g. "Save and re-read" + "Back to editing", "Delete field data" + "Cancel",
   "Switch to replace" + "Cancel", as the justification) or specify the fallback that actually applies (e.g. the
   wrapper itself wraps as a last resort).
3. **Test the stacking scenario, not only one-line labels.** The planned e2e (D3, task 1.3) asserts one line box per
   label and no overflow; the guard (task 2.3) pins only `white-space: nowrap`. Nothing fails if the pair splits
   (wrapper removed) or a button lands beside the prompt while its partner drops. Add to the e2e on the reported caller
   at 390 px: both buttons share the same top, and when the row wraps, their top is at or below the label's bottom.
   Extend the guard to pin `flex-wrap: wrap` on the row and the wrapper's presence (a component test asserting both
   buttons are children of `.ui-confirm-inline__actions`), each shown failing under a mutation.
4. **Correct D1's DESIGN.md rationale.** Replace "that rule is about shell layout" with what the text says
   (`DESIGN.md:402-403` names "stacking a row") and why the choice complies: intrinsic wrapping is gated on available
   width, not on input device, so it is width-gated; a viewport breakpoint would also miss narrow containers at
   desktop width. The planning record must not misquote the binding standard.
5. **Close the AC2/AC3 evidence gaps.**
   a. Overflow measure: D2 defines overflow as "row right edge vs container right edge". For an `inline-flex` row in a
      shrink-to-fit parent (a table cell, a flex item without `min-width: 0`) the container grows with the row, so
      this passes vacuously. Also record, per caller at 390 px, `document.documentElement.scrollWidth <=
      clientWidth` and the nearest scroll container's scrollWidth before vs after.
   b. AC2 says every caller is checked at 390 px. D2's escape ("unreachable ... covered by computed-style evidence")
      does not meet that: computed style is not a check of the screen. Every caller here is reachable through the API
      (a removed panel = create pipeline/Output/panel, then delete the Output; UpsertSourceConfig = a pipeline with an
      upsertsource step). Require all 12 (13 render sites, counting AgentMemoryList twice) in the running app; a caller
      that truly cannot be reached is raised to the orchestrator, not substituted.
   c. AC3 asks for a check in the running app against DESIGN.md in both themes. The plan records only numbers. Add a
      task to capture AFTER screenshots per caller at 390 px and desktop in light and dark (plus BEFORE at 390 px for
      the reported caller), persisted with `persist-evidence.sh` at capture time and cited by `ref=` in the evidence
      tables.

### Non-blocking notes

- The stacked label line and pair line both start at the row's left edge (`justify-content` default). That suits
  left-aligned forms; in a right-aligned context (`text-align: right` actions cells) a stacked row with a label would
  look odd, but the only labelled callers are in forms/toolbars, so no change is needed unless the after table shows
  one.
- Planner note on missing tap expanders for most callers: agreed it is out of scope; report it as a candidate
  follow-up to the orchestrator only if the evaluator judges it material.
