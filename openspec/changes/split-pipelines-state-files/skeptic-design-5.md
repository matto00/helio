## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Scope: design D4a plus tasks C8, 4.1a and 4.2 (the uncommitted design.md/tasks.md edits on top of branch HEAD
d0ac2d752155248367f3f41ed8b201675756fecf, base a6aaa3a54). I judged them against base
`frontend/src/features/pipelines/ui/PipelineDetailPage.test.tsx` (3,992 lines; still unsplit at HEAD).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Base header, re-read (`git show a6aaa3a54:...` into scratch `skeptic-design-5/base.tsx`):**
  - There is one `jest.mock` (:67-96), and its factory holds only `jest.fn()` literals.
  - There are 20 `jest.mocked` handles (:97-116) and two file-level bare calls (:129, :222).
  - The only `let` is `restorePhoneShell` (:390), and its hooks are at :391-396.
  - Every other file-level declaration (:120-388, :3087, :3653) is a `const`, `function` or `type`.
  - No moved declaration references a handle or `restorePhoneShell`: grepping `Mock` in :130-400 hits only the :222
    bare call. So D4a's "handles stay per part" option is feasible, and so is "handles move to a non-factory fixtures
    module".
  - No moved fixture is mutated anywhere in the file. A grep for assignment, push or splice on `stepCatalogFixture`,
    `defaultPipeline`, `emptyAnalyzeResponse`, `persistedPreviewStep` and `singleRowCatalogEntry` returned 0 hits.
    Moving them therefore cannot introduce shared state across tests.
  - There is no `resetModules`, `isolateModules` or `doMock` in the file, so the "per test file registry" claim in
    D4a's identity bullet holds.
- **The mechanism, freshly re-run.** I re-ran the round-4 scratch probe with `--no-cache` and a new cache dir
  (`.concertino/scratch/HEL-1966/skeptic-design-5/probe-rerun.txt`). The results were identical to round 4:
  - (a) the delegated `require`-only factory is hoisted above the imports, and handle identity holds through a
    separate handles module: 2 tests passed;
  - (b) with the `jest.mock` statement deleted, the test goes red (`Received: "real"`);
  - (c) when the factory module also imports the mocked path, identity forks;
  - (d) a factory referencing an imported binding fails with a TDZ `ReferenceError`.

  D4a now covers every one of these:
  - the handle-location rule and the factory-module import ban address (c);
  - the `require(...)` form addresses (d);
  - red arm (1) addresses (b).

  In the real file, deleting the `jest.mock` statement from a part is guaranteed red. The two file-level bare calls
  stay in every part (they are never omitted), and `jest.mocked` is only a cast, so the `.mockRejectedValue` call at
  :129 throws while the module loads.
- **Lint and typecheck of the delegating form.**
  - `eslint.config.cjs:121-125` turns `@typescript-eslint/no-require-imports` off for `**/*.test.{ts,tsx}`.
  - Many existing tests already use `require` inside `jest.mock` factories (for example
    `features/panels/ui/PanelList.test.tsx:28`).
  - So no lint-disable is needed. The factory module itself uses no `require`.
- **The helper is never a test file.**
  - `frontend/jest.config.cjs` `testMatch` covers only `src/**/*.test.ts(x)`.
  - `features/pipelines/test/` already hosts 7 `PipelineDetailPage*Helpers.tsx` modules from cycle 1.
  - `failClosedRoleGuard.test.ts:10-16` matches only `canEdit|canRun|editable|isOwner = true`, `readOnly = false` and
    optional role props. The moved header has none of these (`callerRole: "owner"` at :230 is an object property, not
    a match).
- **Size.**
  - The declarations D4a moves come to about 290 lines: `axiosError` ~8, `stepCatalogFixture` ~88, the analyze and
    pipeline fixtures ~22, the types ~22, `makeStore` ~86, the render/open helpers ~35, and the factory body
    ~30 → 3.
  - Taking that off the worst measured single-group part (503, `evidence/header-budget-pdp.txt`) leaves about 225 lines
    after the added imports.
  - The fixtures helper is about 300-340 lines with imports; the factory module is about 30.
  - Every file fits at or under 400. D4a keeps a split-the-helper fallback and the escalate rule.
- **D6(b) cannot pass while a factory changed: the RULE is now sufficient.**
  - (a) the first argument must be byte-identical;
  - (b) the second argument must be exactly `() => require(p).name()`;
  - (c) the body must be a single `return` whose expression equals base;
  - (d) the factory module's imports are listed, and none may be a mocked path.

  An extra top-level statement in a helper module is an unmatched leaf, because D6(b) flattens helper modules too.
  That covers all three round-4 gaps (i)-(iii).
- **D6(b) red arms do NOT prove the rule's central comparison.** The sixth arm's two variants are:
  - adding a statement before `return`, which rule (c)'s "exactly one return statement" SHAPE check catches;
  - changing the delegating arrow body, which rule (b) catches.

  Neither one exercises the "`<expr>` is whitespace-normalised byte-identical to the base factory's returned
  expression" comparison. A parity script that checks only shape and never compares the expression passes the green
  run and both sixth-arm variants.

  D4a's own red arm (2) is a jest-behaviour red, not a parity red. It cannot stand in here, because some factory keys
  are never referenced by any test: `deletePipelineSchedule` (:81), `grantPipelinePermission` (:91) and
  `addPipelineRoot` (:93) appear only in the factory. Dropping or changing such a key may leave every part green, so
  parity is the only guard for them, and that guard is unproven. This is exactly the "factory changed and D6(b)
  passed" case the gate asked about.
- **Smaller gap in the same rule:** rule (b) constrains only the second argument. A third argument added to a
  delegating call (for example `{ virtual: true }`) is not named as a failure.

### Verdict: REFUTE

D4a's approach, handle-identity provisions, intercept proof, helper-not-a-test rule and size budget are all sound and
grounded. One narrow, named defect remains: the parity guard for delegated factories has no red arm on its core
expression comparison. Fixing it is a wording addition to D6(b)/D4a and task 4.2. It does not change the approach.

### Change Requests

1. **Add a third variant to the sixth D6(b) red arm that mutates the factory's returned expression, and close the
   arity gap.**
   - **Design D4a, "D6(b) for this file", Sixth red arm:**
     - Add variant (iii): in a scratch copy, delete one key that no test references from the helper factory's
       returned object, for example `addPipelineRoot: jest.fn(),` (base :93). Parity must go red on the
       expression-equality check, and the output must name that check, not the shape check.
     - In the same sentence, add to rule (b) that the delegating call has exactly two arguments. A third argument
       fails parity.
   - **tasks.md 4.2:** change "sixth arm (delegated-factory change, two variants)" to "three variants: extra
     statement, changed arrow body, changed returned expression".
   - Record all three variants in `evidence/decl-parity-*.txt`.

### Non-blocking notes

- The example helper names are inconsistent:
  - D4a names the factory module `test/pipelineDetailPageMockFactories.ts` in the "Moved once" bullet;
  - its `jest.mock` example requires `../test/pipelineDetailPageMocks`;
  - the existing siblings use PascalCase (`PipelineDetailPage*Helpers.tsx`).

  Pick one name so that `split-map.txt` and the parity's `<rel path>` resolution agree.
- tasks.md C8 still says "one-line delegating `jest.mock` calls". D4a correctly says statements, because Prettier
  wraps the line. Align the wording.
- When the fixtures module imports `PipelineDetailPage`, the reducers and the store, each part's module-load order
  changes. Nothing in the header has an import-time side effect that depends on that order: `installPhoneShell` runs in
  `beforeEach`. Still, keep the parts' remaining imports in base order.
- D4a red arm (3), "re-declare a reconfigured handle locally", is weak for `jest.mocked` handles, because a local
  `jest.mocked(x)` is the same instance. The per-handle identity check is the real proof here. Consider phrasing arm
  (3) as re-declaring the handle as a fresh `jest.fn()`.
- Probe sources are in `.concertino/scratch/HEL-1966/skeptic-design-4/probe/`, and the fresh re-run output is in
  `.concertino/scratch/HEL-1966/skeptic-design-5/probe-rerun.txt`. Both are in the main checkout.
