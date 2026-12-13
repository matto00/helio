## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 840d58e907c3734102f678c5179d5c87be8eb4c7 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Round-1 CR1 (the spec delta claimed more about focus than the guard does): addressed.** `specs/state-surface-contrast-guard/spec.md`
  now limits the ancestor clause to hover ("For a hover state ... while the pointer is over the element"). It also
  says a focus state is read at the same point, with ancestors in whatever state the focus forcing produces, and that
  ancestor `:focus-within` styling is not measured. This matches the proposal's non-goal and design D2's added
  sentence. Ground truth: `forceFocusVisible` forces CDP state on one node only (probe.ts:77), so the wording is
  accurate.
- **Round-1 CR2 (the visible-hover cell (b) was under-specified): addressed.** D3 now requires that (b)'s hover clears
  1.10 against both the rest surface and W, so only (a) changes verdict between the two runs. It states the red
  precondition (W clears 1.10 against the rest surface) explicitly. It also takes up the round-1 non-blocking notes:
  the rest surface comes from a parent, so the row adds no stray `fail`; it separates this check from
  `check:state-contrast:selftest`; task 3.3 runs `check:e2e-types`; and the risks list covers the `oklab` /
  `parseColor` crash case ("never wrapped in a catch").
- **The mechanism still matches the code.** In `probe.ts:45-46` the backdrop is read before the state loop. Hover is
  a real pointer (68-75). The colour is read after `settleTransitions` (90-91) and reset at 99-103. The composite at
  144-154 uses the rest backdrop. D2's placement (after settle, before reset, pre-loop call removed) is the minimal
  correct change.
- **The fix resolves the fixture as D3 predicts.** `backdrop.ts:18-58` starts at `el.parentElement` and stops at the
  first opaque `rgb(` layer:
  - **Cell (a), with the fix:** the walk reaches the hovered `tr` = W. The composite of W over W gives 1.00, so the
    verdict is `fail`.
  - **Cell (a), before the fix:** the walk reaches the parent rest surface, so the cell passes (red).
  - **Row candidate:** its backdrop is the un-hovered parent surface, and W clears it, so it passes in both versions.
  - **Base diff:** the base snapshot stays a rest read, and `ownChanged` is still true (transparent to W), so the
    base diff is unaffected.
- **The spec scenarios match the fixture's assertions.** The three scenarios (identical hover fails, differing hover
  passes, the rest-read mutation goes red in CI) correspond to the assertions on (a) and (b) in D3 and to the
  mutation in task 3.2.
- **Gate commands exist.** `package.json:71-72,77`: `check:e2e-types`, `check:state-contrast:selftest` and
  `e2e:state-contrast-guard` (a path prefix the new spec name matches).
- **Red-first order is planned (C12).** Spec written, red run committed as .txt (2.2), then the guard is edited (3.1),
  then the mutation is run (3.2).
- **Escalation threshold carried over.** D5 and task 4.1 stop and report at more than 5 surfaces, and 4.2 requires
  both themes. Both match the driver constraints.
- **Scope.** AC1 is covered by D2 and 3.1, AC2 by D3/D4 and 2.x/3.2, and AC3 by D5 and 4.x. The non-goals (the
  HEL-1582 inline copy, the focus-presence probe) do not drop any AC.

### Verdict: CONFIRM

### Non-blocking notes

- Make W an opaque `rgb()` colour (no alpha). `readBackdrop` only treats a layer as resolved when it serializes as
  `rgb(`, so a translucent W keeps walking and composites differently. "Opaque" in D3 already implies this, so it only
  needs to be followed.
- Task 1.2 says "lane servers". Per the driver constraints, the executor must start them only through
  `start-servers.sh`, with `DATABASE_URL` exported in the same command.
- `tasks.md` has an empty "Standing Constraints" heading. It is harmless template residue.
