## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 06baa006712e074be01927c25b4a122fdf5ee1ff (base 1173de3a4775eed7073d9deb73d96d8beaa30457, resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (each gap closed in `eslint.config.cjs`):
  - Gap 1 is a new `no-restricted-properties` block (`eslint.config.cjs:167-191`) that ignores `frontend/src/config/env.ts` and the test globs.
  - Gap 2 narrows the exemption through `allowedApiUrlParent` (`eslint.config.cjs:7-13`). It allows the first argument of get/post/put/patch/delete and the `url` property of `request`'s first argument.
  - Gap 3 adds a third selector, `TemplateLiteral:has(> TemplateElement:not(:first-child)[value.raw=/^\/api(\/|$)/])`, in the same HEL-2117 block (`eslint.config.cjs:160-164`).
  - No local rule was needed.
- AC2 (check cases per gap, each shown red by a mutation, selftest green on the real config):
  - The check has must-report and must-not-report cases for all three gaps, plus an exact column-27 position check for gap 2.
  - The selftest adds mutations (e), (f) and (g), and all three are green on the real config.
- AC3 (lint at zero warnings, any new disable carries a reason): lint is clean (see Phase 2), and the diff adds no `eslint-disable` lines.
- Driver additions:
  - The red premise is committed first: `03e95edd8` holds only `evidence/red-premise.txt` and comes before the implementation commit `06baa0067`.
  - design.md records the enumeration of templates with an empty first quasi: 0 sites for gaps 2 and 3, and only `config/env.ts` for gap 1.
  - No file is near 400 lines: 226, 139 and 113 lines.
- Silent reinterpretation: the one widening (`httpClient.request({ url })` is now allowed) is deliberate and documented. It is in design D2, the proposal, the spec delta and the red-premise annotation, and it matches the ticket's list of request methods.
- Planning artifacts match what shipped. design.md's "Implemented (D2/D3 outcome)" section records that `:first-child` works, that the third-selector option was taken, and that no local rule was needed. `openspec validate close-api-url-guard-gaps --strict` passes.
- Scope: only the lint config, the two check scripts and the change dir changed. There is no production source change.
- The `CONSTRAINTS` list in workflow-state.md is empty.

### Phase 2: Code Review — PASS
Issues: none blocking.

I ran every gate myself in WORKTREE_PATH, with `nice -n 19`:
- `node scripts/check-api-url-guard.mjs`: OK, exit 0
- `node scripts/check-api-url-guard.selftest.mjs`: OK, exit 0
- `npm --prefix frontend run lint`: exit 0 (`--max-warnings=0`)
- `npx prettier --check` on the three touched files and the change dir: clean

I reproduced the red results myself. Fixtures are in the main checkout's `.concertino/scratch/HEL-2132/eval-*.cjs`, and each is a mutation different from the executor's:
- `eval-mut-1`: only `:first-child` removed from the get/post exemption. Red on `gap2 second argument` and the column-27 position check (exit 1).
- `eval-mut-2`: the gap-3 selector kept but changed to `TemplateElement:first-child`. Red on `gap3 interpolation first` and `gap3 two interpolations` (exit 1).
- `eval-mut-3`: `config/env.ts` removed from the gap-1 block's ignores. Red on `gap1 read inside config/env.ts` (exit 1), so the env.ts allowance is itself guarded.
- `eval-base-config.cjs`: base `1173de3a4`'s `eslint.config.cjs`, run with the new check. Its output matches the committed `red-premise.txt` line for line: all 8 must-report cases plus the expected `request config url` and position failures.
- The executor's `mutation-e/f/g.cjs`, re-run: each is red with the same output as the committed evidence.

Code quality:
- Factoring the exemption into `allowedApiUrlParent` removes the duplicated selector text. That is DRY with no over-engineering.
- The HAZARD comment is kept and extended to `no-restricted-properties`.
- The messages name HEL-2132 and say how to fix the problem.
- Typing is not applicable (CJS/MJS config scripts). There is no dead code.

### Phase 3: UI Review — N/A
None of the changed files match the Phase 3 triggers: this is lint config, scripts and openspec/changes only, not `frontend/**` or `openspec/specs/**`. There is no runtime change, so per the orchestrator brief no servers were started.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- `evidence/green.txt` records `wc -l` as 132/109 for the two scripts, but the committed files have 139/113 lines. The green run was captured before the final formatting pass. This does not affect the verdict, because I ran the gates myself on the committed HEAD.
- A template that matches both template selectors (for example `` `/api/${x}/api` `` outside an allowed builder) would get two identical reports. This is cosmetic.
