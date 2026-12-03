## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Deliverable: HEL-1965 (sub-wave 3a, features/panels). Reviewed at HEAD 64a64faed9bda0b88a4309e060c816e04a363a05
(the base; no commits; the change dir is untracked). I formed my own view before reading skeptic-design-1.md to -3.md.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/split-panels-files-over-400/HEL-1965`.
- **Scope.** `git ls-files frontend/src/features/panels | xargs wc -l`, filtered to files over 400 lines, gives 27 files
  and 20,440 lines. Removing the 4,051-line JSON fixture leaves 26 files and 16,389 lines. That matches HEL-1965
  (Linear), ticket.md, proposal.md and design.md. A grep of the change dir for the parent epic's number finds 0 hits.
- **Round-3 CR1 (repeat vs move contradiction): resolved in substance.**
  - D4 now has one precedence rule. (R) means repeated: jest calls, hooks, mutable bindings, anything a repeated hook
    or mock factory reaches, and every describe-scoped declaration. (M) means moved once: other file-level
    declarations used by two or more parts.
  - D6(b) counts an imported (M) declaration as present, and fails when an (R) declaration is found only in a helper.
  - D6(b) adds red arm (4).
  - The crossFilterServer example (`let allRows` :47, `beforeEach` :104-114) is classified correctly as (R).
  - C8 records the rule.
- **Round-3 non-blocking notes: all three acted on.**
  - `legendOpt` and `measuredPieLegendOverlap` are now conditional on where the range starts (D2).
  - Deduplication is per part copy (D6(b)).
  - The scratch jest config copies the preset, `moduleNameMapper` and setup files (D6(e)).
- **Precedent for `features/<x>/test/` helper modules exists:** `features/home/test/homeFixtures.ts` and
  `features/sources/test/sampleFixtures.ts`. `tsconfig.json` includes all of `src`.
- **A new probe: top-level statements in the 18 test files that are not imports, declarations, jest calls, hooks,
  describes or tests.** Command: `grep -nE '^[A-Za-z_$(]'`, excluding those keywords. It finds exactly one shape, in 4
  files:
  - `ui/detailModal/PanelDetailModal.test.tsx:22`: `ownDashboardsInThisFile("d1", "dashboard-1");`
  - `ui/PanelCard.crossFilterServer.test.tsx:22`: `ownDashboardsInThisFile("dashboard-1");`
  - `ui/PanelCard.crossFilter.test.tsx:15`: `ownDashboardsInThisFile("dashboard-1");`
  - `ui/PanelCardHeader.refreshFullscreen.test.tsx:21`: `ownDashboardsInThisFile("d1", "dashboard-1");`

  `src/test/seedOwnedDashboard.ts:49-56` defines `ownDashboardsInThisFile`. It registers a `beforeEach` and an
  `afterEach` that set and clear `declaredOwnedIds`. `src/test/renderWithStore.tsx:218` reads those ids to seed owned
  dashboards. Per the comment at `seedOwnedDashboard.ts:3-5,38-41`, a file that does not make the call stays on the
  fail-closed, non-owner read path. So this call is file-level setup: a hook pair behind a plain function call.
  All 4 files are over 400 lines and must be split.

### Verdict: REFUTE

The revision closed round 3's contradiction properly, and I found no new contradiction in the repeat-or-move rule
itself. One gap remains. It belongs to the class round 1 refuted (a part loses setup and still passes for the wrong
reason), and it sits in 4 of the 18 files at base. A sonnet executor reading D4 and D6(b) literally cannot handle it
correctly. There is also a count contradiction that the round-3 revision introduced. Both fixes are text only.

### Change Requests

1. **D4's (R) list and D6(b)'s setup-leaf definition do not cover a hook-registering helper call such as
   `ownDashboardsInThisFile(...)`. As written, the checks are either blind to it or red when a split is correct.**
   - **(R) does not name it.** D4's (R) lists "every `jest.*` call ..., every hook, every MUTABLE binding, ...".
     Syntactically, `ownDashboardsInThisFile(...)` is none of these: it is a bare call expression.
   - **Neither does D6(b).** Its per-part setup set names `jest.mock`/`doMock`/`unmock`, `jest.setTimeout`,
     `jest.useFakeTimers`, the four hooks, and `let`/`const`/function declarations. It does not name this call. Its
     multiset deduplication applies only to "a setup leaf (hook, `jest.*` call, describe- or file-scoped declaration)".
   - **An AST script that follows the text reads this call one of two ways, and both are wrong:**
     - **The call is not collected as a leaf.** A part that drops it is invisible to both the multiset and the
       per-part check. That part's `renderWithStore` tests then run on the fail-closed, non-owner path. Any test that
       still passes there (an absence assertion, or a mock that serves both read routes) passes for the wrong reason.
       This is the round-1 CR1 failure mode.
     - **The call is collected as an ordinary non-setup leaf.** Then it is not deduplicated. Correctly repeating it
       in N parts gives N copies against base's 1, so the multiset check is red when the split is correct. This is
       the round-2 and round-3 inversion class.
   - **Required changes:**
     - In D4 (R), add: every top-level or describe-scoped bare call statement that is not `describe`/`it`/`test` is
       repeated verbatim in every part that opens that scope. Name `ownDashboardsInThisFile` (it registers
       `beforeEach`/`afterEach`, `src/test/seedOwnedDashboard.ts:49-56`) as the base example in the 4 files above.
     - In D6(b), add such statements to both the per-part, per-scope setup set and the deduplicated setup-leaf
       category. Make them never omittable, like hooks.
     - Mirror the rule in C8 (or a new C9) in tasks.md.
     - Optional but cheap: make red arm (2) or (3) also cover deleting `ownDashboardsInThisFile` from one part of one
       of the 4 files.

2. **D6(b) says "red three times" and then lists four red arms, (1) to (4). tasks.md 4.2 lists only three, without
   arm (4).**
   - Arm (4), a declaration neither repeated nor imported, is the one round 3 asked for to show that the (M) import
     rule cannot hide an omission.
   - A sonnet executor working from tasks.md 4.2 will skip it, and the evaluator will then fail the run against D6(b),
     which costs an execution cycle.
   - **Required:** change "red three times" to "red four times" in D6(b). Add arm (4) to tasks.md 4.2 (and arm (5) if
     CR1's optional arm is added).

### Non-blocking notes

- **"Six files need this" (D4).** This is a planning estimate, and the executor's boundary choice decides it. The
  per-scope check is what actually binds. No change needed.
- **D4's first bullet group vs (R).** "omitting an unreached `let`/`const`/helper is allowed" is consistent with (R)'s
  "in each part that needs it" and with D6(b)'s listed-omission rule. I checked for a contradiction and found none.
- **Size.** This is still one large sonnet run. The committed groups (D7) keep a resume cheap.

### Gate defect check (CON-160)

No mtime-based evidence was used. Every claim rests on cited file lines and grep output read at 64a64faed.
