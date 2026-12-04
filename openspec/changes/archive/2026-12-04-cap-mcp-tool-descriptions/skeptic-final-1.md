## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `0d9bbf793706342d0ba13620d00a4a9f1b14de96` against the live-resolved base
`7856c18dc08e7f5d24d40a41f33d7b96ba38f630` (`resolve-review-base.sh`, exit 0). All scratch output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1959/skf/`.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/trim-mcp-tool-descriptions/HEL-1959`.
- **Full registry dumps, independent of the executor's scripts.** I dumped `listRegisteredTools()` with descriptions
  from the main checkout (clean, at base 7856c18dc) and from the worktree (`full-base.json`, `full-head.json`).
  - Both have 81 tools with identical names. With `description` removed, every tool is identical between base and
    head. That covers title, inputSchema, outputSchema and annotations.
  - The committed `evidence/registry-sans-descriptions-{before,after}.json` equal my own stripped dumps exactly.
  - Every per-tool number in `evidence/lengths-before.txt` and `lengths-after.txt` matches my measurement.
- **Handlers unchanged.** The non-test source diff (`git diff base...HEAD -- helio-mcp/src/tools/ ':!*.test.ts'`)
  touches only description strings, doc constants and their imports. The deleted `STEP_CONFIG_CATALOGUE` had no
  other user. No handler or schema changed.
- **AC1, every description at most 4096.** The largest head description is 3,963 (UTF-16 units and UTF-8 bytes).
  Ten descriptions changed:
  - add_output 6054→3721
  - add_pipeline_step 25427→2116
  - analyze_pipeline_proposal 6747→2389
  - apply_combined_proposal 6908→3817
  - apply_patch_set 5510→3585
  - apply_pipeline_proposal 4075→2150
  - create_pipeline 6347→3755
  - get_output_history 1573→2240 (grew; it is a destination)
  - propose_pipeline 8176→3151
  - update_output 6277→3737

  `update_dashboard` is unchanged (HEL-1958).
- **AC2, no guidance lost. Sentence-level diff of base against head for each changed tool** (`removed-spans.txt`).
  - Method: I word-diffed every changed description and split each removed span into sentence chunks. I then
    searched for each chunk in the head corpus: all 81 head descriptions, plus `describe_step_type` results for all
    26 types, obtained by CALLING the registered tool through an in-memory MCP client (`stepdocs-head.json`).
  - The joined `describe_step_type` results, `"; ".join(...)`, are a verbatim substring of base add_pipeline_step
    (23,318 characters), so the step catalogue moved intact.
  - Every remaining unreachable chunk is in `apply_combined_proposal`, and the ledger records each one:
    - the "evaluator-final round 2 ... not guessed" provenance parenthetical, whose rule is carried by the three
      sentinel bullets that were kept;
    - "(HEL-914) instead of the old singular `pipeline.source`" (provenance), with "non-empty" kept in the pointer;
    - the per-root paragraph. Its equivalent text is in propose_pipeline: "each root is EITHER ... (`type`/`name`/`config` ...)" and "may be empty to bind the raw source schema unchanged". It is also in apply_pipeline_proposal: "An inline `csv` source is REJECTED at this apply step".

  Nothing an agent needs was deleted.
- **Destinations are the ones named.** Each moved constant sits in its named destination:
  - OUTPUT_CONFIG_KEYS_DOC → add_output
  - COMPARE_CONFIG_DOC → get_output_history
  - CONDITIONAL_FORMATS / INSIGHT / HISTORY_PAYLOADS → update_output
  - CONTROLS_RULES_COPY → apply_proposal
  - COMPUTE_EXPRESSION_DOC → `describe_step_type("compute")`

  `toolDescriptionDestinations.test.ts` asserts each of these through the tool list. It also calls
  `describe_step_type` through the client for every type in `shared-test-fixtures/pipeline-steps/step-type-contract.json`.
- **AC3, guard red first and failable.** I reproduced each of these myself in a detached scratch worktree, which I
  then removed; `git worktree list` shows no scratch entry.
  - **Red at base:** the 0d9bbf793 guard test, run against base 7856c18dc, exits 1 and names exactly the eight
    tools with the ticket's sizes (`red-base.out`).
  - **My own padding mutations at HEAD**, on a tool and module the executor did not touch (`list_dashboards` in
    `tools/read.ts`):
    - `"x".repeat(4100)` → red, `list_dashboards: 4634 characters` (`mut1.out`);
    - `"—".repeat(1500)` → red, `list_dashboards: 2034 characters, 5034 bytes` (`mut2.out`). This proves the
      byte bound is live, not only the character bound.
  - **Destinations test mutation:** `CONTROLS_COPY = CONTROLS_COMBINED_COPY` → red, "CONTROLS_RULES_COPY is in
    apply_proposal's description" (`mut3.out`).
  - **Unit:** UTF-16 code units, matching Claude Code's `description.length`, plus UTF-8 bytes as a hedge. The
    justification is in design D1 and in the test header.
- **C4, tests re-pointed and not loosened.** I read the full test diff. Every removed assertion re-appears against
  its destination with the same strings (the 12 key/shape strings, the 15 conditionalFormats words, the STORED-ids
  sentence, the controls literal, previous_run/custom). Each source gets an extra pointer assertion. Nothing was
  deleted.
- **Spec deltas.** I grepped `openspec/specs` for requirements that read a trimmed description. Each hit either has a
  delta or is kept by a keep-rule (`mcp-step-type-docs` "MAY follow"; `propose_pipeline`'s dry-run requirement is
  unaffected). `openspec validate cap-mcp-tool-descriptions --type change --strict` → "is valid".
- **Gates, re-run fresh in WORKTREE_PATH** (`skf/*.out`), all exit 0:
  - root jest over `helio-mcp/src`, 3 workers, nice 19: 119 suites, 1240 tests, all passed;
  - `check:helio-mcp-types`;
  - `npm --prefix helio-mcp run build`;
  - `npm run lint`, with zero warnings;
  - Prettier `--check` on every changed file;
  - `check:helio-mcp-pack`: OK.

  Touched files are all under 400 lines.
- **No UI change**, so no servers were started. No publish, deploy or push was observed in the diff or the evidence.

### Verdict: REFUTE

One pointer, added by this change, reads wrong to an agent. The brief asks that pointers read correctly, and the
fix-in-PR rule applies.

### Change Requests

1. **`COMPARE_POINTER_DOC` lost its antecedent and now states something false**
   (`helio-mcp/src/tools/outputsDocs.ts:124-126`; it appears in both `add_output` and `update_output`).
   - Current text: "`config.compare` (history baseline) is documented in get_output_history's description;
     anything else is rejected by the backend with a 400."
   - In the original, "Anything else" meant "any compare value other than the enumerated `previous_run`/`1d`/…".
     Those values were moved out, so read literally it now says that anything other than `config.compare` is
     rejected.
   - In `add_output` the very next sentence lists the accepted keys, so the description contradicts itself. The
     MCP-side "this tool does not validate it" fact also left both tools. It now survives only inside
     `get_output_history`, where "this tool" refers to a read tool that takes no config.
   - Reword so the clause scopes to compare values, for example: "`config.compare` (history baseline: its accepted
     values are listed in get_output_history's description) — any other value is rejected by the backend with a
     400; this tool does not validate it." Keep "get_output_history's", which the tests assert.
   - Both descriptions have room: they are at 3,721 and 3,737.
   - Extend the destinations or descriptions test to assert the corrected wording, so a regression goes red.

### Non-blocking notes

- `get_output_history` now ends with the verbatim `COMPARE_CONFIG_DOC`. That text begins "Optional `config.compare` …
  selects the history baseline get_output_history resolves" and ends "this tool does not validate it". Inside
  get_output_history this reads as if the tool takes a `config.compare` input. A short lead-in before the verbatim
  block, e.g. "An Output's `config.compare` (set with add_output/update_output): ", would orient an agent without
  breaking the verbatim test.
- `UPDATE_OUTPUT_KEYS_POINTER_DOC` names keys, aggregation shapes and display formats as living in add_output, but
  unlike `OUTPUT_CONFIG_POINTER_DOC` it does not mention reference lines/bands, heatmap/histogram, or the chart-styling
  rule. An agent updating `referenceLines` would not know their constraints are in add_output. There is budget for it.
- Red-first ordering: the guard test file was committed together with the trim (906c1a4fb). Only the red-run `.txt`
  went into an earlier commit, on a hook refusal that was predicted, not observed. Design D3 allowed that only on an
  actual refusal. The header discloses this honestly, and I reproduced the red run independently, so I do not count
  it as blocking.
- None of the evidence relied on mtime ordering. No gate defect to record.
- Process disclosure: one of my scratch `cp` commands briefly put a file of mine,
  `helio-mcp/docs-head.mts`, into the worktree. I deleted it at once by exact path. `git status` afterwards showed
  only the evaluator's untracked `evaluation-*.md` files.
