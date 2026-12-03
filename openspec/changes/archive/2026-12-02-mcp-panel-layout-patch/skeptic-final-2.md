## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: 23bdfab61f95c999210b4f139410419c83db4995. The diff base was resolved live with resolve-review-base.sh (exit 0): 89dc47139079a4386b635c859ada990ceb1ae1b5.
My scratch output is in /home/matt/Development/helio/.concertino/scratch/HEL-1768/skeptic2/.

### What I verified (with evidence)

- **Spawn guard.** assert-cwd.sh returned `READY ambient=/home/matt/Development/helio branch=feature/mcp-panel-layout-patch/HEL-1768`. The worktree was clean at start and is clean at end (my one mutation was reverted with `git checkout`).
- **Scope.** The diff `89dc47139...HEAD` touches helio-mcp and the change dir only. There are no backend, frontend or schema changes, so no UI review applies. Since round 1 (`2a91f91ca..23bdfab61`), the changes are:
  - a description clause in `placements.ts`;
  - the eslint-disable reason in the seam script;
  - a README reflow;
  - wording in spec.md, design.md and tasks.md;
  - evaluation-1.md, now committed.

  `movePanelsHandler.ts` is byte-identical to round 1.
- **Round-1 CR1 (the cap claim was false): RESOLVED.**
  - spec.md now scopes the 4096 requirement and its scenario to the five layout tools. tasks.md 3.2 and design.md D6 match.
  - The backing test (`movePanelsSeam.test.ts:224-238`) checks exactly those five, so the spec claims only what is tested.
- **Round-1 CR2 (the 12x3 claim was false): RESOLVED.**
  - The scenario now says the auto-layout *requests* 12x3 and that the stored size may be raised to the kind's minimum.
  - The `create_content_panel` description now says "`w`/`h` are raised or clamped to the panel kind's readable min/max, so the stored size may differ".
  - I checked this against `PanelPacker.scala:40-64`: there is a per-kind minW/minH, a maxH of 24, and w is clamped to cols, so both "raised" and "clamped" are accurate.
- **AC1: MET.** `buildPatch` sends only the named breakpoints. Each one is the stored list with only the named fields overwritten. Live seam at HEAD: "one PATCH sent, lg only", "B and C untouched", "result carries the new layoutVersion".
- **AC2: MET.** I traced the code and probed it with my own mutation.
  - Every PATCH passes `base.layoutVersion` as the CAS precondition.
  - On a 409, the retry base becomes `err.current` and only the named changes are re-applied.
  - `changedNamed` stops with `named_panel_changed`, and sends no further PATCH, if any named panel differs in a named breakpoint.
  - The attempt bound is `MAX_ATTEMPTS = 3`.
  - In strict mode a version mismatch writes nothing, and a 409 is rethrown without a retry.
  - **My mutation** (not run in round 1) removed the CAS precondition (`base.layoutVersion` replaced by `undefined`). Result: 4 failed / 19 passed (`skeptic2/mut-nocas.txt`). So the tests do catch the one guard that keeps a stale-read layout from being stored. Reverted.
  - **Live seam re-run at HEAD** (lane DB helio_hel1768, backend 10107, frontend 7200; `skeptic2/seam.txt`): RESULT GREEN, 19/19. Among them:
    - "two PATCHes (first was a real 409)";
    - "rival's move of C survived";
    - "named panel changed -> layout_conflict named_panel_changed";
    - "one PATCH only, rival's A placement stored".

    The throwaway user was deleted by exact (id, email).
- **AC3: MET.** `placementsHandlers.ts:102-121`: create, then a single-item auto-layout (defaulting the missing dimension to 4); the result carries the pack's `layoutVersion`, and a pack 409 is reported as `PlaceOutputsPackConflictError` naming the created id. Live: "sized panel is 12x6 in lg", "A (existing) kept its placement".
- **AC4: MET.** `place_outputs` and `create_content_panel` name both `auto_layout_dashboard` and `move_panels`, and `update_dashboard_layout` names `move_panels`. These are trailing sentences, so they merge cleanly with HEL-1958. The five layout descriptions are under 4096 (test green). The existing description tests and drift guards are green, and `server.test.ts`'s EXPECTED_TOOL_NAMES includes `move_panels`. As round 1 noted, the pre-existing over-cap tools are not grown by this PR.
- **AC5: MET.** The largest created or grown file is 264 lines (`wc -l`).
- **Spec delta is archivable.** `openspec validate mcp-panel-layout-patch --strict` reports "Change 'mcp-panel-layout-patch' is valid". The MODIFIED requirement header matches `openspec/specs/mcp-panel-composition-tools/spec.md:115` exactly.
- **Gates, re-run fresh by me:**
  - `npx jest --maxWorkers=3 helio-mcp` (nice 19): 112 suites / 1157 tests passed, exit 0.
  - helio-mcp `npm run typecheck`: exit 0.
  - `eslint helio-mcp --max-warnings=0`: exit 0.
  - `prettier --check helio-mcp openspec/changes/mcp-panel-layout-patch`: exit 0.
- **Servers** were started via start-servers.sh, with the lane DB exported in the same command. assert-phase reported PASS, and they were stopped via stop-servers.sh ("STOPPED ports=7200,10107").
- **Evidence integrity.** Nothing here rests on mtimes or directory order. Everything rests on command outputs, a mutation result and line citations.

### Verdict: CONFIRM

### Non-blocking notes
- Lines edited in round 2 in spec.md (the Sized content panel THEN line and the Panel-creating tools requirement), design.md D6, and the `create_content_panel` description string in `placements.ts` run past the surrounding wrap width. Prettier accepts them, so this is cosmetic only.
- There is no automated assertion that `update_dashboard_layout`'s description names `move_panels`. The pointer is present in `writeDeletesLayout.ts:118-119`, but a future edit could drop it silently.
- Follow-up candidate for the orchestrator (triage policy, not this PR): the 8 pre-existing tool descriptions over the 4096 cap.
