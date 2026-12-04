## Standing Constraints

- [C1] Only description strings change: no tool name, title, annotation, input/output schema or handler changes; no new tool or resource. Proven by the registry-minus-descriptions diff (task 1.3 / 5.2).
- [C2] Nothing an agent needs is deleted: every removed paragraph is listed in moved-guidance.md with a verbatim destination that a test reads through the MCP client; only provenance notes (ticket ids, review history) may be dropped, each listed.
- [C3] Red first: the guard's red run against untrimmed tools is recorded and committed (as .txt) before any description is trimmed; mutations prove it failable.
- [C4] Existing description-content assertions are re-pointed to the destination, never deleted or loosened.

## 1. Before-state evidence

- [x] 1.1 Measure every registered tool (name, UTF-16 length, UTF-8 bytes) via `listRegisteredTools()`; commit the table as `openspec/changes/cap-mcp-tool-descriptions/evidence/lengths-before.txt` (all 81 tools) and state which are over 4096.
- [x] 1.2 Write a scratch dump script (in the main checkout's `.concertino/scratch/HEL-1959/`) that prints `listRegisteredTools()` with `description` removed, sorted by name, as stable JSON.
- [x] 1.3 Run it against the base commit (detached `git worktree add` under scratch, `npm --prefix helio-mcp ci` there if needed, removed afterwards with `git worktree remove`) and save `evidence/registry-sans-descriptions-before.json`.

## 2. Spec ledger

- [x] 2.1 Grep every `openspec/specs/**/spec.md` for requirements/scenarios that read the description of any tool this change trims (add_pipeline_step, propose_pipeline, create_pipeline, analyze_pipeline_proposal, apply_pipeline_proposal, apply_combined_proposal, apply_patch_set, add_output, update_output, and the destinations). For each one whose text moves, add a MODIFIED delta under `specs/<capability>/spec.md` (header copied exactly; body otherwise kept). Deltas already drafted: `mcp-output-tools` (4 requirements), `pipeline-upsertsource-editor`, `pipeline-union-op`, `pipeline-string-ops-op`, `pipeline-lookup-op`, `pipeline-date-bucket-op`, `mcp-assert-step-authoring`, `pipeline-analyzewithai-editor`, `pipeline-convertformat-editor`, `pipeline-generatetext-editor`. Keep-rules (no delta): rows-preview sentence stays in `apply_combined_proposal` (`pipeline-run-response-preview`, `runCapSeam.test.ts`); `update_output` keeps naming `annotation` (`mcp-panel-composition-tools`). Re-check at least `pipeline-*-op`, `mcp-assert-step-authoring`, `mcp-pipeline-step-placement`, `mcp-patch-set-tools`, `mcp-pipeline-proposal-tools`, `mcp-insight-tools`, `mcp-output-panel-controls`, `mcp-edit-in-place-tools`, `pipeline-analyze-schema-warnings`, `mcp-step-type-docs`.
- [x] 2.2 `openspec validate cap-mcp-tool-descriptions --type change` exits zero.

## 3. Guard (red first)

- [x] 3.1 Add `helio-mcp/src/toolDescriptionCap.test.ts` per design D3 (registry enumeration, non-empty list, non-empty descriptions, length <= 4096 and UTF-8 bytes <= 4096, failure message names every offender with sizes).
- [x] 3.2 Run it against the untrimmed tools; save the red output as `evidence/guard-red.txt` (must name exactly the over-cap tools from 1.1); commit test + red evidence before any trim. If the pre-commit hook refuses, commit the `.txt` alone and record the refusal in `evidence/guard-red.txt`'s header for the PR.

## 4. Trim

- [x] 4.1 Hold each moved block as a named exported constant (reuse existing constants such as `STEP_CONFIG_CATALOGUE`, `COMPUTE_EXPRESSION_DOC` and the ones in `src/tools/outputsDocs.ts`; split a constant where a block moves in parts). Keep every touched file under ~400 lines; split behaviour-preservingly if one would grow past it.
- [x] 4.2 Apply design D2: remove each block from its sources, place it verbatim in its destination, add a pointer naming the destination tool to each source. Keep `STEP_TYPES_PREFIX` first in every step-writing tool and the pipeline-creating insight `reads.outputs` sentence in every pipeline-creating/proposal tool.
- [x] 4.3 Follow design.md's `apply_combined_proposal` budget exactly (it is the one tight source). Target every changed description <= 3,950 characters; if a destination would exceed it, move the block to another existing Output tool and record why.
- [x] 4.4 Re-point (never delete or loosen) each existing test assertion on a moved phrase to its destination; list each re-pointed assertion (file, test title, old tool, new tool) in moved-guidance.md. This includes at least: `stepTypeDocs.test.ts`'s "still carries every per-type doc ... in add_pipeline_step" (becomes a `describe_step_type` assertion), `computeExpressionDescription.test.ts` (COMPUTE in add_pipeline_step/propose_pipeline/analyze_pipeline_proposal), `joinStepSeam.test.ts` (parses the join shape out of add_pipeline_step's description), the two `it.each` blocks in `server.descriptions.test.ts` over Output config tools (keep the literal "rejected with a 400"), the `insightSurface.test.ts` blocks, and `runCapSeam.test.ts` (must stay green unchanged for both apply tools). Also record as re-pointed (not dropped): `server.descriptions.test.ts` ~162-173 "controls: [{ kind:" on apply_combined_proposal (now asserts the pointer names apply_proposal; apply_proposal keeps its own literal case) and `insightSurface.test.ts` ~126-136 "STORED ids" on add_output (destination update_output keeps its own case). Grep every `*.test.ts` under helio-mcp for each trimmed tool name to find the rest.
- [x] 4.5 Write `openspec/changes/cap-mcp-tool-descriptions/moved-guidance.md`: per trimmed tool, every moved paragraph (constant name, first ~80 characters), destination, and any provenance drops.

## 5. Proof

- [x] 5.1 Add `helio-mcp/src/toolDescriptionDestinations.test.ts` per design D4 (destination descriptions contain each moved constant verbatim; each source names an existing destination tool; `describe_step_type` called through the in-memory client returns `STEP_TYPE_DOCS[type]` for every authorable type and contains `COMPUTE_EXPRESSION_DOC` for compute).
- [x] 5.2 Re-run the 1.2 dump on head; save `evidence/registry-sans-descriptions-after.json` and the `diff` output (must be empty) as `evidence/registry-diff.txt`.
- [x] 5.3 Save `evidence/lengths-after.txt` (all tools, before/after for every changed one).
- [x] 5.4 Mutations, each run then reverted, outputs in `evidence/mutations.txt`: (a) pad a description in one module past 4096 → guard red; (b) pad one in a different module → red; (c) register a temporary extra tool with a 5,000-character description → red; (d) remove one moved constant from its destination → destinations test red.

## 6. Gates

- [x] 6.1 helio-mcp full test suite (root jest, which collects `helio-mcp/src/**`), `npm run check:helio-mcp-types`, `npm --prefix helio-mcp run build` (inside the worktree only), `npm run lint`, Prettier check on changed files, `npm run check:helio-mcp-pack`.
- [x] 6.2 Record the list of changed tool descriptions for the PR (so HEL-1958 can rebase; confirm `update_dashboard` is untouched).
