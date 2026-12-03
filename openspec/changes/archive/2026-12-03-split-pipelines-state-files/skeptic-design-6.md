## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Scope: design D4a plus tasks C8, 4.1a and 4.2. These are the uncommitted design.md/tasks.md edits on top of branch
HEAD d0ac2d752155248367f3f41ed8b201675756fecf (base a6aaa3a54). I judged them against base
`frontend/src/features/pipelines/ui/PipelineDetailPage.test.tsx`, which is 3,992 lines and still unsplit at HEAD.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Round-5 CR1 is addressed (`git diff -- design.md tasks.md`):**
  - D6(b) rule (b) now requires that the call has exactly two arguments. A third argument fails unless base had the
    same one, byte-identical.
  - The sixth red arm now has three variants. Variant (iii) deletes an unreferenced key (`addPipelineRoot`, base :93)
    from the helper factory's returned object, and it must fire the returned-expression equality check, not the shape
    check.
  - Task 4.2 names all three variants.
- **The variant (iii) premise is grounded in the base file (`git show a6aaa3a54:<file>`):**
  - `addPipelineRoot`, `deletePipelineSchedule` and `grantPipelinePermission` each occur exactly once in the base file,
    inside the factory.
  - So deleting one of them is invisible to jest, and parity is the only guard. Variant (iii) is exactly the red arm
    that proves that guard fires.
- **Base factory shape (base :67-96).** It is a single `jest.mock` with an arrow whose expression body is `({ ...jest.fn() literals... })`. It has no
  outer-scope references and one comment. The 20 `jest.mocked` handles are at :97-116, and no `mock`-prefixed const is
  passed into the factory. This matches D4a's "per-handle rewiring list expected EMPTY" statement.
- **Round-5 non-blocking notes are resolved:**
  - The helper names are now unified on PascalCase: `PipelineDetailPageMockFactories.ts` and
    `PipelineDetailPageFixtures.tsx`. They are consistent with the 7 existing `PipelineDetailPage*Helpers.tsx` siblings
    (listed from `frontend/src/features/pipelines/test/`), and the `jest.mock` example uses the same name.
  - C8 now says "call statements", and the setup check matches statements, not physical lines.
  - The parts keep their remaining imports in base order.
  - Arm (3) is now "re-declare as a fresh `jest.fn()`".
- **No defect remains on the four questions asked.** I re-checked each one against D4a as written:
  - **Behaviour change.** Moved declarations are never reassigned. Hooks, mutable bindings, describe-scoped
    declarations and bare calls stay per part, in base order. `restoreAllMocks` moves verbatim.
  - **Mock interception and handle identity:**
    - each `jest.mock` statement stays in every part;
    - the factory module is barred, transitively, from importing any mocked path (this is the fork that the round-4
      probe showed);
    - red arms (1)-(3) cover interception;
    - a per-handle `requireMock` identity check covers all 20 handles.
  - **Size.** Every part and every helper must be at or under 400 lines after Prettier. Helpers split further if
    needed, and an escalation is required if a part still cannot fit one test group. The round-5 arithmetic (about 225
    lines for the worst part, a fixtures helper of about 300-340 lines) has not changed, because the moved set is the
    same.
  - **Parity passing while a factory changed.** Rules (a)-(d) together with variants (i)-(iii) prove each of the
    following:
    - the shape check;
    - the delegating-body check;
    - the expression check;
    - the arity check;
    - an extra helper statement is an unmatched leaf.

### Verdict: CONFIRM

### Non-blocking notes

- **Expression comparison detail.** The base expression is the parenthesised `({ ... })` arrow body, and the helper's
  is `return { ... };`. The parity script should unwrap the `ParenthesizedExpression` (or compare the inner object
  literal's text) so that the green run is not a false red. It should compare source text including comments: the
  HEL-719 comment at base :88-89 moves verbatim, and an AST-only comparison would silently ignore a dropped or edited
  comment. That is harmless either way, but the evidence should say which comparison was used.
- **Variant (ii) needs a real check.** Variant (ii), "spread adding `extra`", changes the arrow body. Make sure it
  fires rule (b) by an actual normalised-text check and not by an incidental parse failure.
