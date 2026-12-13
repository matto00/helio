## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 840d58e907c3734102f678c5179d5c87be8eb4c7 (planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Incident premise.** `openspec/changes/archive/2026-12-11-audit-table-stable-widths/evaluation-3.md:44-66` records
  the id wash `--app-surface-raised` on a row whose hover is also `--app-surface-raised`, scored 1.119 / 1.161 against
  the resting backdrop. Matches proposal/design.
- **Current guard order.** `e2e/support/state-surface-contrast-guard/probe.ts:45-46` reads `readBackdrop` and the rest
  `readSnapshot` before the `for (forced of ["hover","focus"])` loop (line 48); the hover branch (68-75) hovers the
  parent (`xpath=..`) then the candidate with a real pointer; `settleTransitions` (90) then only `readSnapshot` (91);
  reset `mouse.move(0,0)` (99). The composite at 144-154 uses the rest `backdrop`. Design's Context is accurate.
- **Claim 1 (real pointer hovers ancestors; CDP forcing is node-only).** The real pointer path is what the guard
  already uses for hover (`locator.hover({ force: true })`, which moves the mouse to the element centre without
  actionability checks), and `:hover` from hit-testing applies to the whole ancestor chain. CDP is used only for focus
  (`e2e/support/forceFocusVisible.ts`: `CSS.forcePseudoState` with `["focus","focus-visible"]` on one nodeId, no DOM
  focus), so it sets nothing on ancestors. D1 also requires a recorded `matches(":hover")` probe (task 1.3), so the
  claim is to be measured rather than assumed. Sound.
- **Claim 2 (moving the read is the whole fix).** `readBackdrop` (`backdrop.ts:18-60`) reads live computed styles, so
  called after `settleTransitions` while the pointer is over the element it returns the hovered row. `settleTransitions`
  awaits every `CSSTransition` from `document.getAnimations()` (`settleTransitions.ts:20-26`), ancestors' row-hover
  transitions included, so the ancestor read is not mid-transition. The `base` diff (105-112) concerns the element's
  own appearance and is unaffected. For the fixture's wash cell: base ownBg transparent, state ownBg W, changed; with
  the fix the backdrop is the hovered row W, ratio 1.00, `fail`. Sound.
- **Claim 3 (fixture runs with no servers, in the default project and CI shards).** `playwright.config.ts`:
  `testDir: "./e2e"`, no `testMatch` (default `*.spec.ts`), non-prod project `{ name: "dev", grepInvert: /@prod-build/ }`;
  the new filename does not match any `testIgnore` entry. `globalSetup` is `startUserRegistry()` plus the web-fonts
  check; the only `webServer` is the local fonts server Playwright starts itself. No app server is needed for
  `setContent`. `scripts/e2e-shard.mjs` discovers via `playwright test --list` and gives an unknown file the median weight
  (`scripts/e2e-shard/partition.mjs:25-28`), so it is sharded without editing `e2e/shard-weights.tsv`. The imports
  `probeView` pulls in (`stateContrast.mjs`, `stateContrastProbe.ts`, `constants.ts`) have no DB/server side effects.
  It also matches `npm run e2e:state-contrast-guard` (path prefix `e2e/state-surface-contrast-guard`). Confirmed.
- **Claim 4 (red then mutation order).** D4/tasks 2.1-3.2: spec written and run red on the current code and committed
  as .txt before `probe.ts` is touched; fix; mutation restores the pre-loop read and must go red naming cell (a). The
  ordering satisfies C12. Red happens for the right reason only if W clears 1.10 against the rest surface (D3 says so).
- **Population.** `INTERACTIVE_SELECTOR` (`stateContrastProbe.ts:31-32`) includes `tbody tr` and
  `[tabindex]:not([tabindex='-1'])`, so the fixture rows and both `tabindex=0` cells are candidates. The cells have no
  focus styling, so their FOCUS verdict is `fail` (`stateContrast.mjs:214-218`). D3 asserts on HOVER verdicts only,
  which is correct, but see note.

### Verdict: REFUTE

Two cheap but real defects in the artifacts: the durable spec delta asserts more than the design implements, and the
fixture spec's colour constraint does not cover what task 2.2 requires of it.

### Change Requests

1. **The spec delta contradicts the proposal's non-goal on focus.** `specs/state-surface-contrast-guard/spec.md`
   says the check SHALL resolve the backdrop "while the probed state is applied ... so that every ancestor whose
   appearance that state changes ... contributes". "Probed state" covers focus too, but the proposal non-goals exclude
   measuring `:focus-within` ancestor styling, and the focus path (`forceFocusVisible.ts`, CDP forcing on one node, no
   DOM focus) never sets `:focus-within` on any ancestor. An ancestor whose `:focus-within` style changes therefore
   would NOT contribute, and the merged spec would state a guarantee the guard does not keep. Fix: scope the ancestor
   clause to hover (pointer-driven ancestor `:hover`). Add one sentence saying a focus state is read at the same point,
   with ancestors in whatever state the focus forcing produces, and that `:focus-within` ancestor styling is not
   measured. Keep design D2 consistent with that wording.
2. **The fixture's visible-hover cell (b) is under-specified for the red run.** D3 requires only that (b)'s hover
   "clears 1.10 against W". Task 2.2 requires (b) to PASS on the unmodified guard, which compares it with the RESTING
   row surface, not W. A (b) colour that clears W but not the rest surface makes the red run fail on (b) too, and the
   red evidence stops isolating the defect. Fix: in D3, require (b)'s hover to clear 1.10 against BOTH the rest surface
   and W, so it passes before and after the fix and only (a) flips. Optionally also state that (a)'s rest-surface ratio
   is >= 1.10, which D3 already implies, as the explicit red precondition.

### Non-blocking notes

- Hovered-ancestor colours now reach `parseColor`, which throws on anything other than `rgb()`/`color(srgb ...)`. A
  non-candidate ancestor with a `color-mix(in oklab ...)` hover (serialized `oklab(...)`) would crash the whole spec
  rather than count as `unresolved`. Row hovers are already parsed as candidates' own state colours, so the risk is
  small. If D5's run hits it, treat it as a finding to analyse and do not wrap it in a catch.
- The proposal calls the fixture "the failability self-test". The base spec's self-test requirement is about
  `check:state-contrast:selftest` (a pure core). The fixture is an e2e spec gated by the CI `e2e` job. Saying so in D3
  avoids a reader looking for it in the selftest. Task 3.3 should also run `npm run check:e2e-types`, which CI runs on
  e2e TypeScript, in addition to frontend typecheck.
- Fixture rows (`tbody tr`) are candidates too. The rest surface should come from the row's own background or from a
  parent, chosen so the row's hover still clears its own backdrop. Then the fixture's own row does not add a stray
  `fail` that someone might later assert on by count.
