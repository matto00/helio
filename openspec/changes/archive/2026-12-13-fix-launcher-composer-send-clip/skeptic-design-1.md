## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 00b548cf42f442aa72bfa4b4750152c0b582b062 (branch bug/quick-launcher-send-clip/HEL-2063). Spawn-cwd guard: READY.

### What I verified (with evidence)
- **Artifacts read in full:** ticket.md, proposal.md, design.md, tasks.md, specs/chat-message-composer/spec.md, plus
  the lane constraints.
- **The design's CSS claims hold on the live tree:**
  - `MessageComposer.css`: `.message-composer__actions` is `display:flex; justify-content:flex-end; gap:var(--space-3)`
    with no `flex-wrap`.
  - `.message-composer__submit` has `height: var(--control-md)` and gets `min-height:44px` under
    `@media (max-width:768px), (pointer:coarse)`.
  - `ModelPicker.css`: `.model-picker { flex:0 1 260px; min-width:0; margin-right:auto }`. This matches the design's
    quote exactly.
  - `Modal.css`: `.ui-modal--lg { width:min(720px, calc(100vw - 32px)) }`, and `.ui-modal__body` has
    `overflow-y:auto; padding:var(--space-5)`. Setting `overflow-y` makes the x-axis compute to auto as well, so
    candidate (b), clipping by the body, is real and worth measuring. The HEL-746 comment names the quick-launcher and
    the "Review proposal" Modals, as D2 says.
  - `QuickLauncherOverlay.tsx` uses `Modal` with `size="lg"`. `shared/ui/tapTarget.css` holds the touch gate that D2
    refers to.
- **Root-cause discipline:** the design correctly says the cause is NOT yet confirmed. It names three cause candidates
  that can be told apart, requires a probe (D1, measurements.md) before any fix, and escalates if the premise is false.
  This satisfies systematic-debugging.
- **Premise risk is covered:** `ModelPicker.tsx:35` returns null until `/api/assistant-models` loads. Whether the
  picker even renders in the lane backend is therefore part of D1's "if the launcher does NOT clip, escalate" check.
- **The spec delta targets an existing capability:** `openspec/specs/chat-message-composer/spec.md` exists and has four
  requirements. The ADDED requirement neither duplicates nor contradicts any of them.
- **Every AC is covered by tasks:**
  - AC1 (390 px, Send whole and tappable, both themes) → D3 assertions plus tasks 3.1/3.3.
  - AC2 (e2e red on main, green with the fix) → tasks 2.1, 3.1, 3.2, with the red run committed as .txt before the fix.
- **Scope:** CSS fix plus one e2e spec, which matches the ticket. The non-goals are explicit. There is no API or schema
  impact, so no contract delta is needed.
- **Lane constraints are reflected:**
  - per-test users
  - no model call and no ANTHROPIC_API_KEY dependency
  - DATABASE_URL exported for Playwright and cleanup
  - start-servers.sh and stop-servers.sh
- **Placeholders / ambiguity:** no TODO or TBD. D4 leaves the e2e tier helper for the executor to find. This is
  acceptable: it is bounded ("reuse existing support helpers, never a manual DB edit"), and `e2e/support/` holds
  assistant-related helpers (askFixtures.ts, hel1746-ask-ui.ts). `e2e/hel1774-modal-scroll-shell.spec.ts` already
  opens the quick launcher, which is precedent to reuse.

### Verdict: CONFIRM

### Non-blocking notes
- The spec requirement says 375, 390 and 768 px, but the e2e asserts only 390 px; 375 and 768 are covered only by the
  D1 measurement. The AC asks only for 390, so this is acceptable. The cheapest option is to parameterise the
  containment test over 375 and 768 if the spec stays fast. Otherwise record the 375 and 768 results in
  measurements.md as the evidence for those two widths.
- The 1280 px same-row test, and probably the `/chat` 390 px test (if `/chat` does not clip on main), will pass on
  main. They are guards, not red-first proofs. Label them as guards in the spec and in measurements.md, and rely on
  the task 2.2 mutation to show they can fail.
- In the `/chat` scenario, "its visible container" is less exact than the launcher scenario. In the test, assert
  against the nearest ancestor that clips (overflow other than visible) and the viewport, the same as D3.
- If the fix is `flex-wrap: wrap`, check that the `margin-right:auto` on the picker still right-aligns Send once it
  wraps, in both themes, as D2 intends. A wrapped flex line with a single item and `justify-content:flex-end` will
  right-align. Confirm it in the screenshots.
