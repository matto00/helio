## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 906c1a4fb7d3402150d6cf0213e4e370d994b87e against base 7856c18dc08e7f5d24d40a41f33d7b96ba38f630 (resolved live with resolve-review-base.sh).
My scratch output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1959/eval/`. The detached verification worktree I created there was removed afterwards; `git worktree list` shows no scratch entry.

### Independent verification (fresh runs, not the executor's evidence)

- **Lengths.** I dumped `listRegisteredTools()` on base and head with my own script (`eval/dump.mts`). Head has 81 tools and none is over 4096 characters or bytes. The largest is `get_workspace_context` (3947 characters, 3963 bytes), which this change does not touch. Exactly 10 descriptions changed, and they match files-modified.md's list. `update_dashboard` is unchanged.
- **Registry minus descriptions.** I sorted keys deeply, then compared base and head: **identical** (121,078 bytes each). The keys are `_meta, annotations, execution, inputSchema, name, title`. The executor's `registry-sans-descriptions-before.json` matches my base dump.
- **Reachability.** I split every base description of the 10 changed tools into sentences and searched for each one in (all head descriptions + every `describe_step_type` result).
  - Every sentence was found verbatim, except three kinds of artifact:
    - **add_pipeline_step:** the 26 per-type docs, split at the catalogue's `"; "` joiner. Each one of the 26 `STEP_TYPE_DOCS` entries is in the base description verbatim and is returned verbatim by `describeStepType`.
    - **The compute lead-in:** "A `compute` step's config is " + `COMPUTE_EXPRESSION_DOC`. The doc itself is in `describe_step_type("compute")`.
    - **apply_combined_proposal:** the provenance drops and the de-duplicated roots paragraph, both listed in moved-guidance.md. The facts they carried (non-empty roots, EITHER sourceId OR inline spec, steps may be empty, inline csv rejected at apply) are still in the roots pointer, `propose_pipeline` and `apply_pipeline_proposal`.
  - Nothing that is guidance was deleted.
- **Red-first is genuine.** In a detached worktree at base 7856c18dc, I placed only the head's `toolDescriptionCap.test.ts` and ran it. It went red (1 failed, 1 passed) and named exactly the eight tools with the same sizes as `evidence/guard-red.txt` (`eval/guard-red-base.out`). guard-red.txt was committed in fb7ca9537, before the trim commit.
- **The guard can fail; I re-ran two mutations of my own in a detached worktree at HEAD.** Each was reverted, and the worktree was then removed.
  - **(1) Byte bound only:** 50 em dashes prepended to `get_workspace_context` (read.ts, a module the executor did not mutate). The test went red with `get_workspace_context: 3997 characters, 4113 bytes`. The characters were under the cap, so this proves the byte bound is live.
  - **(2) Destination removed:** `COMPARE_CONFIG_DOC` removed from `get_output_history`. `toolDescriptionDestinations.test.ts` went red ("COMPARE_CONFIG_DOC is in get_output_history's description").
- **Test-file diff.** No test file or `it` was deleted. Each assertion on a moved phrase was moved to the destination, and the full key/word lists were kept. `runCapSeam.test.ts` is unchanged and green.
- **Gates (in WORKTREE_PATH), all exit 0:**
  - root jest over `helio-mcp/src` (nice 19, 3 workers): 119 suites, 1240 tests. Both new test files and all re-pointed files ran.
  - `npm run check:helio-mcp-types`
  - `npm --prefix helio-mcp run build`
  - `npm run lint` (zero warnings)
  - Prettier check on every changed file
  - `npm run check:helio-mcp-pack`
  - `openspec validate cap-mcp-tool-descriptions --type change --strict` ("valid")
  - After all of them, `git status` was clean.
- **File sizes.** No touched file is over 400 lines. The largest is `outputs.ts` at 374 (base 367). The new tests are 49 and 170 lines.

### Phase 1: Spec Review — FAIL
- Every AC is addressed:
  - every description is at most 4096;
  - the guidance moved to `describe_step_type` and to sibling descriptions, proven by tool calls and the tool list;
  - the guard enumerates the live registry and has mutation proof;
  - HEL-1958: `update_dashboard` is untouched and the changed descriptions are listed.
- The driver brief is met. That covers the before table, the destination tests calling the destination, the registry dump diff, the named unit and its justification, and the build inside the worktree only.
- Constraints C1 (registry identical), C2 (ledger plus destination tests) and C4 (no assertion deleted or loosened) are honored.
- C3 is met in substance: the red evidence was committed before the trim, and I reproduced it independently.
- Issue (CR 2): task 3.2 is ticked, but its "record the refusal in `evidence/guard-red.txt`'s header" clause was not done. The header does not say that the test file was not part of fb7ca9537, or why. So a reader who checks out fb7ca9537 to reproduce the red run finds no test file there. The scratch logs show no commit attempt containing the failing test either: the refusal was predicted, not observed.
- The spec deltas match the implementation. I also checked: `mcp-step-type-docs` allows the move ("MAY follow"); `assistant-insight-proposals` concerns the backend KeysDoc, not helio-mcp; `mcp-pipeline-proposal-tools` and `pipeline-analyze-schema-warnings` keep their phrases. No delta is missing.

### Phase 2: Code Review — FAIL
- Issue (CR 1, dead code caused by this PR, Fix-in-PR):
  - `helio-mcp/src/tools/stepTypeDocs.ts:293-294`: `STEP_CONFIG_CATALOGUE` now has no importer anywhere in the repo. Its doc comment ("for the descriptions that have always carried them") is now false.
  - `helio-mcp/src/tools/outputs.ts:73-75`: this PR re-exports `ADD_OUTPUT_UPDATE_POINTER_DOC`, `COMPARE_POINTER_DOC` and `UPDATE_OUTPUT_KEYS_POINTER_DOC` from `outputs.ts`, but nothing imports them via `./outputs.js`. `outputs.ts` uses them through its own import at lines 59-61, and the test imports them from `outputsDocs.js`.
  - Lint does not catch unused exports, so this is the reviewer's call under "No dead code" / Fix-in-PR.
- Everything else is clean:
  - only description strings changed;
  - pointers are named constants shared by the source and the tests;
  - `CONTROLS_COPY` = `CONTROLS_RULES_COPY + CONTROLS_COMBINED_COPY` is byte-identical for its three remaining users (confirmed by the registry dump: those descriptions are unchanged);
  - no magic values, no new types or escape hatches, no over-engineering.

### Phase 3: UI Review — N/A
Only `helio-mcp/**` and `openspec/changes/**` changed. No frontend, ApiRoutes, `schemas/` or `openspec/specs/` file changed, so no servers were started, as the brief asked.

### Overall: FAIL

### Change Requests
1. Remove the dead exports this PR created:
   - Delete `export const STEP_CONFIG_CATALOGUE` and its comment at `helio-mcp/src/tools/stepTypeDocs.ts:293-294`.
   - Drop `ADD_OUTPUT_UPDATE_POINTER_DOC`, `COMPARE_POINTER_DOC` and `UPDATE_OUTPUT_KEYS_POINTER_DOC` from the `export { ... } from "./outputsDocs.js"` block at `helio-mcp/src/tools/outputs.ts:73-75`. Keep `OUTPUT_CONFIG_POINTER_DOC` and `OUTPUT_CONFIG_SHORT_POINTER_DOC`, which `pipelineProposal.ts`, `pipelines.ts`, `refinement.ts` and `combinedProposal.ts` import through `outputs.js`.
   - Update the first row of `moved-guidance.md` to name `STEP_TYPE_DOCS` (each entry) instead of the deleted constant.
   - Re-run the gates. The registry dump must stay identical, since descriptions are built from the same strings.
2. In `openspec/changes/cap-mcp-tool-descriptions/evidence/guard-red.txt`, add a header line saying:
   - the guard test file was not committed with this evidence: it lands in 906c1a4fb;
   - why: the pre-commit hook runs the full jest suite, so a commit containing a failing test cannot pass it. If that was predicted rather than observed, say so.
   - how to reproduce: place `helio-mcp/src/toolDescriptionCap.test.ts` from 906c1a4fb on base 7856c18dc and run it.

   This is the recording that task 3.2 requires "for the PR".

### Non-blocking Suggestions
- `server.descriptions.test.ts` ("documents compare on add_output, update_output, create_pipeline, propose_pipeline only") now asserts `get_output_history` contains "compare" and "previous_run". The base `get_output_history` description already satisfied both. With `COMPARE_CONFIG_DOC` removed from `get_output_history` (my mutation 2), that test stayed green. Coverage is held by `toolDescriptionDestinations.test.ts`, which went red. To make the in-place assertion bite, assert a phrase that only `COMPARE_CONFIG_DOC` carries (e.g. `custom:`).
- `get_output_history` now carries `COMPARE_CONFIG_DOC`, which reads "...selects the history baseline get_output_history ..." inside get_output_history's own description. This is harmless, but reads oddly.
