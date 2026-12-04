## Skeptic Report — final gate (round 2, skeptic-final-2.md)

This is a cold, independent review. I reviewed HEAD `e3bf0bc2e9337b7b2acad0c5bef661b4cadea346`. The base, resolved live by `resolve-review-base.sh` (exit 0), is `7856c18dc08e7f5d24d40a41f33d7b96ba38f630`. All scratch output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1959/skf2/`. I treated the reports as claims and checked each one against ground truth.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/trim-mcp-tool-descriptions/HEL-1959`.

**Registry dumps (my own script).** I wrote `skf2/dump.mts`. It runs `createServer` and an in-memory MCP `Client`, then:
- calls `listTools()`;
- writes the full descriptions (`base-descs.json`, `head-descs.json`);
- writes the registry without descriptions, deep-sorted (`*-sans.json`);
- calls `describe_step_type` through `client.callTool` for all 26 types in `shared-test-fixtures/pipeline-steps/step-type-contract.json` (`*-stepdocs.json`).

I ran it against two trees. Base is the clean main checkout at 7856c18dc. Head is the worktree.
- Both have 81 tools.
- `diff base-sans.json head-sans.json` is empty. Names, titles, input/output schemas and annotations are unchanged.
- The committed `registry-sans-descriptions-{before,after}.json` evidence files differ only in key order. Parsed, they are equal to my dumps.
- The `describe_step_type` results are identical between base and head. That tool did not change.

**Handlers unchanged.** In `git diff base...HEAD -- helio-mcp/src ':!*.test.ts'` I read every hunk. Only description strings, doc constants and their imports/exports changed. The deleted `STEP_CONFIG_CATALOGUE` was used only by `add_pipeline_step`.

**AC1: every description is at most 4096.** On head the maximum is 3,963 code units / 3,963 bytes (`get_workspace_context`, which was not touched). No tool is over either bound. Ten descriptions changed:

| Tool | Before | After (code units / bytes) |
| --- | --- | --- |
| add_output | 6054 | 3773 / 3779 |
| add_pipeline_step | 25427 | 2116 |
| analyze_pipeline_proposal | 6747 | 2389 |
| apply_combined_proposal | 6908 | 3817 |
| apply_patch_set | 5510 | 3585 |
| apply_pipeline_proposal | 4075 | 2150 |
| create_pipeline | 6347 | 3755 |
| get_output_history | 1573 | 2306 (a destination, so it grew) |
| propose_pipeline | 8176 | 3151 |
| update_output | 6277 | 3846 |

`update_dashboard` is byte-identical between base and head, so it does not collide with HEL-1958.

**AC2 / C2: no guidance lost.** I ran a word-level diff of base against head for each changed tool (`skf2/spans.py`). I split each removed span into sentence chunks and searched for each chunk in the head corpus. The corpus is all 81 head descriptions plus the 26 `describe_step_type` results obtained through `callTool`.
- `add_pipeline_step`: every one of the 26 `describe_step_type` results is a verbatim substring of the base `add_pipeline_step`. The JSON-example chunks my splitter flagged come from inside those per-type docs, which are delivered verbatim by the tool.
- `apply_combined_proposal`: the only unmatched chunks are the ones the ledger lists.
  - Provenance, not guidance: the "evaluator-final round 2 ... not guessed" parenthetical, and "(HEL-914) instead of the old singular `pipeline.source`". The three sentinel bullets that carry the rule are kept.
  - The de-duplicated per-root paragraph. Its equivalent fragments are present in head: `propose_pipeline` "each root is EITHER an existing caller-owned `sourceId` OR an inline new-source spec" and "may be empty to bind the raw source schema unchanged"; `apply_pipeline_proposal` "An inline `csv` source is REJECTED at this apply step". The combined tool shares `pipelineProposalInputSchema` with those tools, so the pointer to them is truthful.
- Every other removed span is reachable verbatim:
  - `OUTPUT_CONFIG_KEYS_DOC` is in `add_output`.
  - `COMPARE_CONFIG_DOC` is in `get_output_history`.
  - `CONDITIONAL_FORMATS_CONFIG_DOC` and `INSIGHT_CONFIG_DOC` are in `update_output`.
  - `CONTROLS_RULES_COPY` is in `apply_proposal`. `CONTROLS_COPY` is still byte-identical for `apply_proposal`, `propose_dashboard` and `replace_dashboard_contents`.
  - `COMPUTE_EXPRESSION_DOC` is returned by `describe_step_type("compute")`.

**Pointers read correctly to an agent.** I read every changed description in full.
- The round-1 defect is fixed. `COMPARE_POINTER_DOC` now reads "`config.compare` (history baseline: its accepted values are listed in get_output_history's description): any other value is rejected by the backend with a 400; this tool does not validate it." The clause is scoped to compare values and no longer contradicts the key list that follows it in `add_output`.
- `get_output_history` now has the lead-in "An Output's `config.compare` (set with add_output/update_output): ".
- `UPDATE_OUTPUT_KEYS_POINTER_DOC` now names heatmap/histogram, chart styling and reference lines/bands. Both round-1 non-blocking notes are taken.
- Each pointer names a tool that exists, and the content named is actually in that tool.
- `update_output` keeps the chart `annotation` mention and "A key already stored on an Output may be re-sent unchanged."
- `add_output` keeps "Creating an insight does not render it ... or refresh_insight".
- `STEP_TYPES_PREFIX` is still first in the step-writing tools.
- The pipeline-creating `reads.outputs` sentence is kept everywhere.

**AC3 / C3: the guard is registry-wide, red first and failable.** I checked this in a detached scratch worktree under `skf2/wt`, with node_modules symlinked. I removed it afterwards (`git worktree list` has no skf2 entry).
- **Red at base.** I placed the HEAD guard file on 7856c18dc. It exits red and names exactly the eight ticket tools with the ticket's sizes: add_output 6054, add_pipeline_step 25427, analyze 6747, combined 6908, patch_set 5510, create 6347, propose 8176, update 6277.
- **My own padding mutations,** on a module and tool the change did not touch (`move_panels`, `tools/movePanels.ts`):
  - `"é".repeat(2100)` gave "move_panels: 3650 characters, 5750 bytes", which is red. This proves the byte bound is live.
  - `"x".repeat(4000)` gave "move_panels: 5550 characters, 5550 bytes", which is red.
- **Destination mutation.** Removing `OUTPUT_CONFIG_KEYS_DOC` from `add_output` turned 4 tests red across the destinations, descriptions and insight suites.
- **The guard has no hard-coded tool list.** It enumerates `listRegisteredTools()` and has a floor of at least 81 tools.
- **Unit:** UTF-16 code units, matching Claude Code's `description.length`, plus UTF-8 bytes as a stricter hedge. This is justified in design D1 and in the test header.
- **Ordering disclosure.** The guard file landed together with the trim, in 906c1a4fb; only the red `.txt` was committed first. `guard-red.txt` discloses this honestly, and I reproduced the red run myself.

**C4: re-pointed tests, nothing deleted or loosened.** I read the full test diff.
- Every assertion string removed from a source tool reappears against its destination:
  - the 12 key/shape strings on `add_output`;
  - the 15 conditionalFormats words on `update_output`;
  - the STORED-ids sentence and the insight keys on `update_output`;
  - the `controls: [{ kind:` literal on the three dashboard tools;
  - `previous_run` on `get_output_history`, plus the new `custom:<ISO-8601 duration>` check.
- Each source also gains a pointer assertion.
- The join-shape seam now parses `describeStepType("join")`.
- `runCapSeam.test.ts` is unchanged and green.
- The new destinations test calls `describe_step_type` through the MCP client for every fixture type and uses `toBe(STEP_TYPE_DOCS[type])`.

**Spec deltas.** I grepped `openspec/specs` for requirements that read a trimmed tool's description, its compute grammar or the stored-ids text. The only remaining hit, "propose_pipeline's description matches the dry run", is unaffected. `openspec validate cap-mcp-tool-descriptions --type change --strict` prints "is valid" (exit 0).

**Gates,** re-run fresh in WORKTREE_PATH (`skf2/*.out`). All exited 0.

| Gate | Result |
| --- | --- |
| `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src` | 119 suites, 1240 tests, all passed |
| `npm run check:helio-mcp-types` | exit 0 |
| `npm --prefix helio-mcp run build` | exit 0 |
| `npm run lint` | `--max-warnings=0` clean |
| Prettier `--check` on every changed file | clean |
| `npm run check:helio-mcp-pack` | OK |
| openspec strict validate | valid |

Every touched source and test file is under 400 lines; the largest is `outputs.ts` at 372.

**No publish, deploy or push.** None appears in the diff or the evidence. No UI changed, so I started no servers.

### Verdict: CONFIRM

### Non-blocking notes
- `add_pipeline_step` now says "call describe_step_type({type}) ..." twice: once in `STEP_TYPES_PREFIX` and once in its own sentence. This is harmless redundancy.
- `get_output_history`'s moved block still opens "Optional `config.compare` (HEL-1273) selects the history baseline get_output_history resolves ..." and ends with "this tool does not validate it". The new lead-in orients an agent well enough, and the statement stays true for a read tool.
- None of this evidence depends on mtime ordering. I record no gate defect.
