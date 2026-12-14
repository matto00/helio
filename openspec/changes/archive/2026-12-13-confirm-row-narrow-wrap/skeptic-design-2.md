## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD dfe26be6305ce4c8b41af30a3d71410ac7f0234d (change dir untracked on top of it). Artifacts judged as they
stand now; the round-1 report was read only to check its change requests against the current text.

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=.../scratch/driver branch=bug/confirm-row-narrow-wrap/HEL-2054`.
- Read lane-constraints.md, ticket.md, proposal.md, design.md, tasks.md (with Standing Constraints C1/C2),
  specs/shared-confirm-inline-layout/spec.md.
- Premise, live tree: `frontend/src/shared/ui/ConfirmInline.css` `.ui-confirm-inline` is `display: inline-flex;
  align-items: center; gap: var(--space-2)`, no `flex-wrap`, no `white-space` on either button; `ConfirmInline.tsx`
  renders the optional label span and both buttons as direct children. Word-by-word squeezing is the expected failure.
- Caller count: `grep -rln ConfirmInline frontend/src --include=*.tsx` (minus tests and the component) gives exactly
  the 12 callers in ticket.md. No caller passes `className` to `ConfirmInline` (multiline grep for `<ConfirmInline ...
  className` returned nothing), so no caller restyles the row root.
- Wrapper safety: every external selector into the row is a descendant selector
  (`RemovedPanelStackItem.css:14,46,51` and its test `:70,73` use `.ui-confirm-inline button`;
  `DatasetSchemaEditor.tsx:138`, `useDatasetRowGridDerived.ts:123` query `.ui-confirm-inline__cancel-btn`;
  `e2e/hel2010-source-warning-spacing.spec.ts:136` targets the row). The only component-test selector is
  `.ui-confirm-inline__label` (`ConfirmInline.test.tsx:28`). The mandatory `ui-confirm-inline__actions` wrapper breaks
  none of them.
- DESIGN.md rationale: `DESIGN.md:402-405` reads "phone-shaped LAYOUT (stacking a row, ...) stays width-gated" in
  contrast to the `(pointer: coarse)` tap-target gate. design.md D1 now quotes this correctly and argues compliance
  (intrinsic wrapping is width-gated). Sound.
- Layout mechanics (reasoned, to be measured): with `flex-wrap: wrap` on the row and a non-shrinking, non-wrapping
  pair wrapper, flex line breaking uses the label's max-content size; when label + pair exceed the row, the pair moves
  as one item to the next line, and a long label alone on its line still shrinks to its min-content and wraps its own
  text. Without a label the row holds one item, so table callers (unlabelled per-row delete/revoke) cannot change
  shape beyond `nowrap` labels. The inline-flex-in-shrink-to-fit risk is named in Risks with a measured remedy.
- Round-1 change requests, all resolved in the current text:
  1. Wrapper mandatory, with its own `flex-wrap: nowrap; flex-shrink: 0` (D1, tasks 2.1).
  2. Unreachable overflow fallback removed; replaced by measured pair widths at 390 px and a stop-and-report rule
     (D1 Overflow, task 1.2, Risks).
  3. e2e asserts shared top and pair-below-label when wrapped; guards pin `flex-wrap: wrap`, `nowrap` and the wrapper,
     each shown failing under a mutation (D3, tasks 1.3, 2.3).
  4. D1's DESIGN.md citation corrected.
  5. Overflow measured by `documentElement.scrollWidth` plus the scroll container (C2, D2); all 13 render sites in
     the running app, unreachable raised not substituted (C1, D2); AFTER screenshots per site, both widths and themes,
     persisted with `persist-evidence.sh` at capture time (D2, task 3.3).
- AC trace: AC1 -> spec requirement + D1 + e2e D3 (red first, task 1.3); AC2 -> C1, tables 1.2/3.2 at 390 and
  1280 px, desktop-height scenario in spec; AC3 -> task 3.3 screenshots light/dark, desktop and 390 px, judged at the
  final gate against DESIGN.md. hel2010 12 px gap re-run (task 3.1). No scope drift; label wording, tap expanders,
  HEL-2050/2051 excluded. No API/schema change, so no contract delta is needed.
- No placeholders/TBD in any artifact.

### Verdict: CONFIRM

### Non-blocking notes

- spec.md scenario "Source settings confirm row at 390 px" phrases its overflow THEN as "row's right edge does not
  extend past its container's right edge", the comparison C2 calls vacuous on its own. The e2e (D3 b) and tables use
  `documentElement.scrollWidth`, so behaviour is covered; the executor should assert the page-level measure, not only
  the edge comparison, when implementing that scenario.
- D3 (d) "when the row wraps": detect wrap deterministically (pair wrapper top > label top) rather than by row height,
  so the assertion cannot pass vacuously when the label is absent or the row did not wrap. At 390 px on the reported
  caller the row is expected to wrap; assert that it did, so (d) is exercised.
- Stacked pair is left-aligned under the prompt (default `justify-content`). All labelled callers are forms/toolbars,
  so this suits them; judge visually at the final gate.
