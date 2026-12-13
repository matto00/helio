## Context

See proposal.md (Why). In `e2e/hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts`, `measureControl`
calls the spec's inline `readBackdrop(locator)` once, BEFORE its `for (state of ["hover","focus","pressed"])` loop,
with the pointer parked at (0,0). Each state then forces itself (hover: `locator.hover({ force: true })`, the real
pointer; focus: `forceFocusVisible` over CDP; pressed: CDP `CSS.forcePseudoState(["active"])`), settles transitions,
reads the control's own state, resets, and composites/compares against the resting `backdropLayers`/`backdrop`. The
same resting layers feed the focus indicator ratio.

HEL-2099 fixed the identical defect in the shared guard (`e2e/support/state-surface-contrast-guard/probe.ts`) by
calling `readBackdrop` (from `state-surface-contrast-guard/backdrop.ts`) after `settleTransitions` and before the
reset. That walker also reports `resolved: false` for an ancestor with opacity < 1 or an opaque colour under a
background image; the inline copy here ignores both.

Live CSS relevant to the hovered-ancestor case: `PipelineSpine.layout.css` gives `.spine-row:hover` the
`--app-surface-raised` fill, and `PipelineSpine.rowMenu.css` overrides it to `transparent` and moves the hover onto
`.spine-row__select:hover` (`--app-surface-raised`). So today the step row passes honestly; reinstating the row hover
is exactly the invisible-wash shape (1.00 against the hovered row, the raised rung against `--app-bg` at rest).

## Goals / Non-Goals

Goals: every state in this spec is evaluated against the backdrop painted during that state; a hovered-ancestor case
proves it, red on today's code and red under a mutation restoring the rest read; real findings fixed in this PR; this
spec's page loads wait on the app boot signal.

Non-goals: moving this spec onto `probeView` (D1); changing `probe.ts`, `backdrop.ts`, `stateContrast.mjs` or any
guard ceiling; the `HEL-1669` second test (it compares the pill against its own rest fill, not a backdrop); fixing the
`:244` candidate flake (report only).

## Decisions

D1. Fix the inline read; do not move onto `probeView`. `probeView` collects candidates itself and measures only hover
and focus with the state-surface verdict. This spec measures twelve named controls, the pressed state, text 4.5:1, the
focus indicator 3:1, and asserts the Run pill hover was seen in both themes; none of that maps onto `probeView`
without changing the shared probe. Instead the spec imports the shared walker `readBackdrop` from
`./support/state-surface-contrast-guard/backdrop` and deletes its inline copy, so there is one backdrop walker.
Alternative rejected: keep the inline walker and only move the call (leaves two walkers that already disagree on
opacity and background images).

D2. Placement: inside the state loop, after `settleTransitions(page)` and the state `readState`, and before the reset
(`page.mouse.move(0, 0)`, blur, `clear()`), call `readBackdrop(locator)`; use THAT read for the state's
`backdropLayers`, opaque `backdrop`, surface composite, text ratio and focus indicator ratio. The pre-loop call is
removed so no code path can use a rest read. Applies to all three states (one rule; for focus and pressed the pointer
is at (0,0), so ancestors are usually at rest, which is then correct by construction).

D3. Unresolved backdrop: when the in-state read reports `resolved: false` and the state changed the background, the
state's verdict is `unresolved` and the test fails naming the control (it never passes on an unmeasurable surface).
When the background did not change, the resolved flag does not matter for the surface verdict (as in `probe.ts`), but
text and indicator ratios still need layers; if unresolved there, record it and fail naming the control. The executor
FIRST probes (before writing the fix) whether any of the 24 control/theme pairs reads unresolved under the shared
walker; if any does, stop and report to the orchestrator before going further (design revision, not a silent
exemption).

D4. Pointer check: in the hover state, also read whether the control itself `matches(":hover")` (same evaluate as the
state read is fine). A hover state where the control is not hovered (pointer intercepted) fails naming the control,
since its reading measures nothing. Record the value in the evidence JSON. If this trips on a current control, stop and
report before changing anything else.

D5. Hovered-ancestor case (the proof): in the first test, after the existing tab mutation, reopen the pipeline in the
dark theme (and repeat in light), inject
`@media (hover: hover) { .spine-row:hover { background: var(--app-surface-raised) !important; } }`, measure a step row
select that is NOT inside `.spine-row--selected` (verify with a locator such as
`.spine-row:not(.spine-row--selected) .spine-row__select`, first match) as control "step row (hovered-row mutation)",
and assert its hover verdict is `fail`. Also assert the control was hovered (D4) so the red is not a skipped read. On
today's code this verdict is `pass` (raised rung vs `--app-bg` at rest), so the assertion is red: that is the red run.
Remove the injected style (or reopen the page) before anything else runs.

D6. Red / green / mutation order (C12): (1) add only the D5 case to the unmodified spec, run the full spec file, save
the red output as `.txt` in the change dir and commit it before touching the measurement; (2) apply D1-D4, run green;
(3) mutation: temporarily move the `readBackdrop` call back before the loop (the exact pre-change placement), run, show
the D5 assertion goes red naming the control, revert, record. Save before/after `console.table` output so every
control's ratio change is visible.

D7. Boot wait: `openPipeline` (`e2e/support/hel1582Phone/seed.ts`) replaces `page.goto(...)` with
`gotoAndAwaitAppBoot(page, ...)` from `../appBootWait`; the following `.spine-row` and `data-theme` waits stay. Shared by
9 spec files plus `c8.ts` and `maximal.ts` (several unrelated helpers share the name `openPipeline`; only the hel1582Phone one changes); it only adds a bounded wait for a request every fresh document load issues. Verify no caller of
`openPipeline` routes or aborts `/api/auth/me` (Planning grep found none). Run, besides this spec, the sibling
`hel1582-mobile-pipeline-motion-and-states-sheet-motion-and-probes.spec.ts` and at least two other `openPipeline`
callers.

D8. Findings: any control/state that newly fails under the corrected read is a real finding: fix it in app CSS in this
PR with an `@media (hover: hover)` rule on the proper raised token (HEL-2099/HEL-2110 precedent), confirm in both
themes in the running app, and list each in the PR body. More than three distinct surfaces: stop and report first.

D9. File length: the spec is 339 lines. If the change takes it past ~400, move `readState`, `measureControl` and the
result types into `e2e/support/hel1582Phone/stateContrast.ts` (behaviour-preserving) in this PR.

## Risks / Trade-offs

- [The shared walker reports `unresolved` where the inline copy measured] → D3 probe first, report before deciding.
- [A pointer-interception check fails a control that measured before] → D4 stop and report; it means the old reading
  measured nothing.
- [Boot wait regresses an `openPipeline` caller] → D7 sample runs; the wait is bounded at 30 s and only fires on a
  request every load issues.
- [Candidate flake `hel1582-mobile-pipeline-motion-and-states:244`] → do not touch its waits beyond D7; report if seen.

## Planner Notes

- Self-approved: fixing the inline read instead of `probeView` (driver's "otherwise" branch, justified in D1); the
  pointer check (D4); including the boot wait in `openPipeline` (driver note, HEL-2111 lane).
