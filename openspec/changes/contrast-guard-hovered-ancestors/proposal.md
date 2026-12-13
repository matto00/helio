## Why

The HEL-866 state-surface contrast guard reads each element's backdrop before it forces hover. An element inside a row
that has its own hover background is then measured against the resting row, not the hovered row it actually sits on.
A cell whose hover wash equals the row's hover (ratio 1.00, invisible) passes. HEL-2075 shipped exactly that and only
a human-like evaluator caught it.

## What Changes

- The guard reads the backdrop while the probed state is applied (pointer over the element, so every ancestor is in
  its real hovered state), and composites and compares against that backdrop.
- A browser fixture spec (no app servers) proves the class: a wash equal to its hovered row's background fails; a
  visibly different hover still passes. It runs in CI and fails if the guard reverts to a pre-state backdrop read.
- Any real page the corrected guard newly fails is fixed in this change, in both themes.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `state-surface-contrast-guard`: the backdrop a state is evaluated against is the backdrop painted while that state
  (for hover: every ancestor the pointer hovers) is applied; an e2e fixture spec proves the hovered-ancestor case.

## Non-goals

- The separate, inline backdrop read in `e2e/hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts` and the
  focus-presence probe (`e2e/support/focusPresenceProbe/`): they are not the HEL-866 guard; a follow-up may be raised.
- Changing the contrast threshold, the classifier, the sampled population or the exemption list.
- Measuring `:focus-within` ancestor styling beyond what the existing CDP focus forcing produces.

## Impact

- `e2e/support/state-surface-contrast-guard/probe.ts` (and possibly `backdrop.ts`).
- New fixture spec under `e2e/` plus its fixture markup; any app stylesheet whose hover the corrected guard fails.
- Every guard spec: `e2e/state-surface-contrast-guard-{routes-light,routes-dense,overlays-chrome,narrow-390,
  narrow-1100-768}.spec.ts`.
