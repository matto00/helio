## Context

See proposal.md (Why). Today `probeView` (`e2e/support/state-surface-contrast-guard/probe.ts`) calls
`readBackdrop(cand.locator)` and `readSnapshot` once per candidate, BEFORE its `for (forced of ["hover","focus"])` loop.
At that moment the pointer is parked at (0,0) (every probe ends with `page.mouse.move(0, 0)`), so no ancestor is
hovered. The hover branch then moves the real pointer onto the element (`locator.hover({ force: true })`, after a
parent hover used to reveal clipped row triggers), settles transitions, and reads only the element's own snapshot. The
state colour is composited over, and compared with, the resting backdrop. HEL-2075's evaluation-3.md measured the
consequence: the audit id wash (`--app-surface-raised`) scored 1.119/1.161 against `--app-bg` although it sat on a row
whose hover is also `--app-surface-raised` (true ratio 1.00).

`readBackdrop` (`backdrop.ts`) walks `parentElement` computed `background-color` (stopping at the first opaque layer,
bailing to `resolved: false` on opacity < 1 or an opaque colour under a background image). It reads whatever computed
style is current, so it returns hovered ancestor colours if it is called while the pointer is over the element.

## Goals / Non-Goals

Goals: evaluate each forced state against the backdrop painted during that state; prove it with a CI fixture that is
red on today's code and red under a mutation reverting the read; keep every guard cell green, fixing real new failures.

Non-goals: see proposal.md. The rest snapshot (`base`, used for the before/after "did anything change" diff) stays a
rest read: that diff is about the element's own appearance and is correct as is.

## Decisions

D1. Mechanism: the real pointer, not CDP `CSS.forcePseudoState(["hover"])`. Hit-testing a real pointer position sets
`:hover` on the target and on every ancestor in the flat tree, which is exactly "every hovered ancestor in its hovered
state" with no enumeration of which ancestors have hover rules. CDP forcing applies `:hover` to the forced node only;
reproducing ancestor hover would mean forcing every ancestor (and could hover ancestors a real pointer would not, e.g.
across a portal boundary). The guard already moves the real pointer, so the fix is only WHEN the backdrop is read.
The executor SHALL confirm this with a probe before relying on it: under the existing hover path, the candidate and its
row ancestor both report `matches(":hover")` in the fixture, and the result is recorded in the evidence. If the probe
shows the candidate itself is not hovered (pointer intercepted), the reading is not trusted (see D2).

D2. Read placement: inside the state loop, after `settleTransitions(page)` and before the reset (`mouse.move(0,0)`,
blur, focus clear), call `readBackdrop` alongside the state `readSnapshot`, and use THAT backdrop for `resolved`, the
opaque backdrop and the composite. Applied to both `hover` and `focus` for one uniform rule (for focus it captures
whatever ancestor state the existing CDP focus forcing produces; usually identical to rest). The pre-loop
`readBackdrop` call is removed so no code path can silently use the rest read. The focus forcing (CDP on one node, no
DOM focus) sets no `:focus-within` on any ancestor, so ancestor `:focus-within` styling is not measured (matching the
spec delta's wording). Alternative rejected: keep the rest read
and ALSO compare against the hovered read (min of both): it would add a second verdict rule and change results for
elements whose ancestors do not hover, for no gain.

D3. Red fixture: a new spec `e2e/state-surface-contrast-guard-hovered-ancestor.spec.ts` that uses `page.setContent`
with inline CSS (no app servers, no login) and calls the REAL `probeView` (never a copy) on a fixture scope, via a
`page.context().newCDPSession(page)` client. Fixture: a `<table>` whose `tbody tr` rests on an opaque light surface and
hovers to a different opaque `rgb()` colour W (no alpha) that clears 1.10 against the rest surface; inside it (a) a `tabindex=0` cell with
`:hover { background: W }` (the invisible wash: 1.00 against the hovered row, ~W-vs-rest against the resting row) and
(b) a `tabindex=0` cell whose hover is a visibly different colour that clears 1.10 against BOTH the rest surface and W,
so (b) passes before and after the fix and only (a) flips. Red precondition: (a)'s W clears 1.10 against the rest
surface. The rest surface comes from a parent, and the row's own hover W clears 1.10 against it, so the fixture row adds
no stray `fail`. This fixture is an e2e spec gated by the CI `e2e` job, separate from the pure-core
`check:state-contrast:selftest`. Distinct first classes so
`describeElement` names them. Assertions on the named elements and their hover verdicts: (a) `fail`, (b) `pass`; also
assert both rows were actually probed (no silent skip). No transitions in the fixture. A dark-variant pair is optional;
one theme suffices for the mechanism. The spec must be picked up by the default e2e project and CI sharding (verify
`testMatch`/`check:e2e-prod-build-projects`), and stay well under 10 s.

D4. Red evidence order (C12): write the fixture spec first, run it on unmodified guard code, commit the red output
(.txt) before editing `probe.ts`; then fix and record green. Mutation: temporarily move the backdrop read back before
the loop (the exact pre-change placement) and show the fixture spec goes red naming cell (a); revert; record both runs.

D5. Coverage regression: run all five guard specs (both themes as they already do) before and after the fix with
`HEL_GUARD_LOG_RATIOS=1`, and compare per-cell pass/fail/unresolved counts. Every new `fail` is a real finding: fix it
in app CSS in this PR (hover must be visible against its hovered ancestor), confirm in the running app in both themes.
More than 5 distinct surfaces: stop and report to the orchestrator before fixing. A rise in `unresolved` that trips
`finishCell`'s per-cell ceiling is analysed, not suppressed (no ceiling or exemption edits without an escalation).

D6. File length: `probe.ts` is 170 lines; the edit is small. The new fixture spec stays well under 400 lines.

## Risks / Trade-offs

- [The fixed guard surfaces many failures] → D5 threshold escalation before fixing.
- [Pointer intercepted by an overlay/sticky cell, so ancestors of a different element are hovered] → pre-existing
  limitation (HEL-1805 centring); the backdrop now reflects the true hover chain, and the change can only make a read
  more faithful. Not widened here.
- [Hovered ancestor gains a background-image or opacity < 1, flipping a cell to `unresolved`] → counted per cell and
  compared before/after (D5).
- [A hovered ancestor serializes as `oklab(...)`, which `parseColor` refuses, crashing a cell] → a finding to
  analyse in D5; never wrapped in a catch.
- [Fixture spec flakes in CI] → static markup, no transitions, no network; mutation-proven.

## Planner Notes

- Self-approved: fixture spec name and location; applying the in-state read to focus as well as hover (D2).
- The HEL-1582 inline copy and the focus-presence probe are out of scope; a follow-up suggestion may be triaged.
