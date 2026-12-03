## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: design D4a and tasks C8 / 4.1a (the uncommitted amendment on top of branch HEAD
d0ac2d752155248367f3f41ed8b201675756fecf, base a6aaa3a54), judged against base
`frontend/src/features/pipelines/ui/PipelineDetailPage.test.tsx` (3,992 lines) and a scratch jest probe.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` gave `READY ambient=/home/matt/Development/helio branch=task/split-pipelines-state-files/HEL-1966`.
- **Base header ground truth** (the base file, lines 1-397):
  - There is ONE `jest.mock` (`../services/pipelineService`, :67-96). Its factory holds only `jest.fn()` literals.
    There is no `mock`-prefixed handle passed into it, so D4a's "created inside the helper factory, read back via
    `jest.requireMock`" clause covers zero handles in this file. It is harmless, but it is vacuous here.
  - There are 20 file-level handles, `const xMock = jest.mocked(x)` (:97-116), and two file-level bare calls that
    reconfigure them (:129 `getPipelineScheduleMock.mockRejectedValue(axiosError(404))`,
    :222 `getPipelineStepCatalogMock.mockResolvedValue(stepCatalogFixture)`).
  - The only mutable binding is `let restorePhoneShell` (:390), and its hooks are at :391-396.
  - The other never-reassigned declarations are `axiosError`, `stepCatalogFixture` (~88 lines), `emptyAnalyzeResponse`,
    `defaultPipeline`, two types, `makeStore` (~86), `renderDetailPage`, `renderDetailPageSettled`,
    `openPipelineActionsMenu` and `openRunHistory`, plus `persistedPreviewStep` (:3087) and `singleRowCatalogEntry`
    (:3653) between describes.
  - In-test `mockReset` appears at :2569, :2585 and :3948, and `jest.restoreAllMocks` at :2674. None of these
    interacts with delegation.
- **Jest preset:** `frontend/jest.config.cjs:5` is `preset: "ts-jest"` (ts-jest 29.4.9, jest 30.3.0). The testMatch is
  only `src/**/*.test.ts(x)`.
- **Scratch probe.** It lives in the main checkout's `.concertino/scratch/HEL-1966/skeptic-design-4/probe/` and runs
  with a scratch config whose rootDir is the worktree's `frontend/` (ts-jest preset). Nothing was written to the
  worktree; `git status` shows only the pre-existing design.md/tasks.md edits. I ran it twice, the second time with
  `--no-cache`, and got the same result both times (`probe-run-1.txt`, `probe-run-2.txt`):
  - (a) `import { realFn } from "../services/svc"` placed above
    `jest.mock("../services/svc", () => require("../test/probeMocks").svcMock())`: **PASS**. ts-jest hoists the
    delegating call above the imports, and a `require`-only factory is accepted. In the same test,
    `jest.requireMock(path).realFn === realFn === helperHandle` (the handle comes from a separate helper that imports
    the mocked path), and `mockReturnValueOnce` on that handle changes the module's behaviour. **PASS.** So D4a's
    hoisting claim and its identity claim both hold for this shape.
  - (b) The same test with the `jest.mock` line deleted goes **red** (`Received: "real"`). This is the mutation arm.
    In the real file it is also guaranteed red: without the mock, `jest.mocked(...)` is only a cast, so the file-level
    `getPipelineScheduleMock.mockRejectedValue` throws a TypeError at module evaluation.
  - (c) **The factory module also imports the mocked path.** Here the helper both exports `svcMock()` and declares
    `realFnMock = jest.mocked(realFn)`. `jest.requireMock(path).realFn === realFn` still holds, but
    **`realFnMock !== realFn`: identity is silently broken**. The helper is re-entered while jest is still running the
    factory, so the factory runs twice and the helper's handle binds to an instance the module registry later
    discards. In this file, a bare call or hook that reconfigures such a handle would configure a dead instance, and
    any `expect(xMock).not.toHaveBeenCalled()` would pass vacuously.
  - (d) A factory that references an imported binding (`() => svcMock()`) fails with
    `ReferenceError: Cannot access 'probeMocks_1' before initialization`. So the `require(...)` form D4a prescribes is
    mandatory, not a style choice.
- **Point (2), the helper is not a test file:** the repo's testMatch only takes `*.test.ts(x)`. The
  `modalDialogRegistry.guard.test.ts:14` scan skips `test` dirs, and `failClosedRoleGuard.test.ts:48` scans every
  non-test `.ts(x)`. `features/pipelines/test/` already hosts 8 helper modules from cycle 1. D4a's checks
  (`--listTests`, no describe/it/hook calls) are adequate.
- **Point (3), size estimate:**
  - What stays in each part under D4a:
    - imports the part actually uses: testing-library 1 line, mobile kit about 13, service names/types about 35 at most
    - one import from the helper module (about 15-35 lines, depending on where the handles live; see CR1)
    - the delegating `jest.mock` (Prettier printWidth 100 wraps it to about 3-4 lines)
    - the two bare calls with their comments (about 10)
    - `let` plus hooks plus comment (about 10)
  - That is about 75-105 lines, against the 345-line R block that `evidence/header-budget-pdp.txt` measured. The worst
    measured single-group part is 503 lines, so it drops to about 260 or less.
  - Helper modules: the fixtures/helpers come to about 300-340 lines including their imports. The mocks factory
    module is about 30 lines.
  - Every file fits at or under 400 lines. D4a also keeps a split-the-helper fallback and an escalate-if-a-group-won't-fit
    rule.
- **Point (1), the mutation proof:**
  - D4a's red arm (1) covers this: one arm per mocked path, and this file has exactly one mocked path. Probe (b)
    confirms the mechanism.
  - Red arm (2) is a jest-behaviour red: a changed factory return value must turn a part red.
  - Red arm (3) plus the identity check catch the probe-(c) fork, but only if the check is run against the handles as
    they actually live at head.
- **D6(b) parity for delegated factories (the specific question asked):** this rule **can pass while a factory
  changed**. D4a compares only "the factory function's returned expression" (whitespace-normalised) and leaves the
  rest of D6(b) unchanged. D6(b) flattens through describe callbacks, loops and `if` blocks, not into function bodies,
  and it lists "import lines" as an allowed difference. Under that literal wording, none of the following is detected:
  - (i) a statement inside the helper factory function before the `return`, such as
    `jest.spyOn(...)`, a `globalThis` assignment, or a local `const jest = ...` that shadows the `jest.fn` the
    identical returned text refers to;
  - (ii) a delegating line whose arrow body is not exactly `require("<helper>").<fn>()`, for example one that passes
    arguments, spreads in extra keys (`({ ...require(h).f(), extra: jest.fn() })`), or names a different exported
    function or helper than the one whose body was compared;
  - (iii) an import line in the factory's helper module that imports the mocked path. Probe (c) shows this changes
    behaviour while every compared text stays byte-identical.

  None of D6(b)'s five red arms exercises a delegated factory.
- **Ambiguity in D4a itself:**
  - Rule (i) moves "every FILE-level declaration that is never reassigned". Taken literally, that includes the 20
    `const xMock = jest.mocked(x)` handles.
  - The identity bullet says handles the file obtains "by importing the mocked module (`jest.mocked(fn)` ...) keep
    doing so unchanged", which reads as "they stay in the part".
  - A competent implementer can read this either way. One of those readings, the handles moved into the same module
    as the factories (D4a's own example name `pipelineDetailPageMocks.ts(x)` invites this), is exactly the
    identity-breaking shape in probe (c).

### Verdict: REFUTE

All three mechanisms D4a depends on hold under ts-jest, as probes (a), (b) and (d) show, and the size budget fits
comfortably. The revisions below are narrow wording and proof additions. They do not change D4a's approach.

### Change Requests

1. **Pin where the `jest.mocked` handles live, and forbid the factory module from importing any mocked path.**
   - In D4a, say explicitly whether the 20 `const xMock = jest.mocked(x)` declarations (base :97-116) stay per part,
     or move to a helper module that is NOT the module the delegating factories `require`.
   - Add the rule that the module(s) required inside a `jest.mock` factory import nothing that resolves to any path
     the file mocks, directly or transitively. Probe (c) shows this silently forks handle identity: the helper's
     handle is not the module's instance.
   - Make the identity check (`evidence/mock-identity.txt`) assert, for each of the 20 handles, the handle as the part
     actually obtains it at head, in at least one part.
2. **Tighten D6(b)'s delegated-factory equivalence so that it cannot pass while a factory changed.** The parity
   script must assert all of the following:
   - (a) The `jest.mock` first argument is byte-identical to base.
   - (b) The second argument normalises to exactly `() => require("<rel path>").<name>()`: no arguments, no spread,
     no chaining. `<rel path>` resolves to a helper module that `split-map.txt` maps to this original, and `<name>`
     is the function whose body is compared.
   - (c) That function has no parameters, and its body is exactly one `return <expr>;` statement. `<expr>` is
     whitespace-normalised byte-identical to the base factory's returned expression.
   - (d) The factory module's import lines are listed in `allowed-diffs.txt`, and none of them imports a mocked path
     (CR1). This takes them out of D6(b)'s blanket "import lines" allowance for this module.
3. **Add a sixth D6(b) red arm for the delegation rule, in a scratch copy.** Add one statement before the `return` in
   the helper factory, OR change the delegating line's arrow body (for example add `, extra: jest.fn()` through a
   spread). Parity must go red. Record it in `evidence/decl-parity-*.txt` with the other five arms, and add it to
   task 4.2's arm list.

### Non-blocking notes

- The "`mock`-prefixed const passed into a factory" clause matches no handle in this file. Consider saying so, so the
  executor does not invent a rewiring and the `allowed-diffs.txt` per-handle rewiring list is expected to be empty.
- "one-line delegating `jest.mock`": at Prettier printWidth 100 the example line wraps. The parity and setup checks
  should match the call as a statement, not as a physical line.
- The `jest.restoreAllMocks()` at base :2674 does not reset `jest.fn` instances under jest 30, so it does not affect
  delegation. Noted only so nobody "fixes" it during the split.
- Probe sources and outputs are in `/home/matt/Development/helio/.concertino/scratch/HEL-1966/skeptic-design-4/`
  (`probe/`, `probe-run-1.txt`, `probe-run-2.txt`). The executor may reuse them for `evidence/mock-delegation-probe.txt`.
