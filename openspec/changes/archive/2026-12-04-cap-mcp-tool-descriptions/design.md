## Context

helio-mcp registers 81 tools (`createServer` in `helio-mcp/src/server.ts`; the test helper
`listRegisteredTools()` in `src/testing/serverSurface.ts` lists them through a real in-memory MCP client, which is the
exact list a client sees). Re-measured at Setup on main 7856c18dc (evidence:
`.concertino/runs/HEL-1959/evidence/premise-validation.md`), eight descriptions exceed 4096 characters, identical to
the ticket's table. The next largest is `apply_pipeline_proposal` at 4,075.

Where the excess comes from (measured, not guessed):

- `add_pipeline_step` embeds `STEP_CONFIG_CATALOGUE` (`src/tools/stepTypeDocs.ts`), 23,318 characters: every
  `STEP_TYPE_DOCS` entry joined. `describe_step_type` already returns each entry verbatim (HEL-1766). Without it the
  description is 2,109 characters.
- `propose_pipeline` and `analyze_pipeline_proposal` embed the compute-expression grammar (`COMPUTE_EXPRESSION_DOC`,
  2,568 characters), which is `STEP_TYPE_DOCS.compute` and so already returned by
  `describe_step_type({type: "compute"})`.
- Eight tools (`propose_pipeline`, `create_pipeline`, `analyze_pipeline_proposal`, `apply_pipeline_proposal`,
  `apply_combined_proposal`, `apply_patch_set`, `add_output`, `update_output`) embed the Output `config` known-keys
  block from `src/tools/outputsDocs.ts` (2,248 characters, measured by the design-gate skeptic); four embed the
  `config.compare` paragraph (666); `add_output`/`update_output` embed `conditionalFormats` (1,014) and insight config
  (1,061); `update_output` embeds `historyPayloads` (898).
- `apply_combined_proposal` embeds the panel `controls` paragraph that `apply_proposal`, `propose_dashboard` and
  `replace_dashboard_contents` already carry verbatim.

The client limit and its unit come from a primary source: HEL-1766 read the installed Claude Code 2.1.333 bundle
(`.concertino/runs/HEL-1766/evidence/description-limit.md`): `if (r.description.length <= Jle()) return`, with
`Jle()` = 4096 (16384 for a tool deferred through tool search), overridable by `CLAUDE_CODE_MAX_MCP_DESCRIPTION_LENGTH`,
cut with "… [truncated]". `.length` on a JavaScript string counts UTF-16 code units.

## Goals / Non-Goals

**Goals:**
- Every registered tool description is at most 4096 UTF-16 code units and at most 4096 UTF-8 bytes.
- Every paragraph removed from a description is still reachable verbatim from a named destination that already
  exists, proven by a test that calls the destination.
- A registry-wide guard that covers tools added later without anyone editing the test.
- Tool names, titles, annotations, input schemas, output schemas and handlers byte-identical except for description
  strings.

**Non-Goals:**
- No new tool, no new MCP resource, no new input field (driver brief: names and input schemas unchanged; destinations
  are tools/resources the server already exposes).
- No rewording of guidance beyond the pointers that replace moved paragraphs. No change to `update_dashboard`
  (HEL-1958's territory).
- No published-package or hosted-connector change (those follow an owner release/deploy).

## Decisions

### D1. The unit is JavaScript string length; the guard also bounds UTF-8 bytes

Claude Code compares `description.length`, i.e. UTF-16 code units, against 4096. The guard asserts that, and also
asserts `Buffer.byteLength(description, "utf8") <= 4096`. Bytes are never fewer than code units for these strings
(an em dash is 1 unit and 3 bytes), so the byte check is the stricter one; it costs nothing today (every description
fits both after this change; before it the same eight tools fail both and no other tool fails either) and protects
against an MCP client that counts bytes, which we have not measured. Alternative considered: units only. Rejected
because the brief asks for the stricter one when unsure, and other clients are unmeasured.

### D2. Destinations are existing tools; each moved block has exactly one owning destination

| Moved block | Removed from | Destination (verbatim) | Reached by |
| -- | -- | -- | -- |
| `STEP_CONFIG_CATALOGUE` (every per-type contract) | `add_pipeline_step` | `describe_step_type` result, one type per call | calling the tool |
| `COMPUTE_EXPRESSION_DOC` | `propose_pipeline`, `analyze_pipeline_proposal` | `describe_step_type({type: "compute"})` result | calling the tool |
| Output `config` known keys per kind, aggregation shapes, chart styling, heatmap/histogram, reference lines/bands, re-send rule, display formats | `propose_pipeline`, `create_pipeline`, `analyze_pipeline_proposal`, `apply_pipeline_proposal`, `apply_combined_proposal`, `apply_patch_set`, `update_output` | `add_output` description | the tool list |
| `conditionalFormats` rule shape | `add_output` | `update_output` description | the tool list |
| insight config (`preset`, `prompt`, `reads`, ...) | `add_output` | `update_output` description | the tool list |
| `historyPayloads` | stays in `update_output` | `update_output` description | the tool list |
| `config.compare` semantics | `add_output`, `update_output`, `create_pipeline`, `propose_pipeline` | `get_output_history` description (the tool that resolves `compare`) | the tool list |
| panel `controls` rules (the two sentences `apply_proposal` carries; the combined-only sentence about the sentinel stays in `apply_combined_proposal`) | `apply_combined_proposal` | `apply_proposal` description (already verbatim there) | the tool list |
| per-root shape of `pipeline.roots[]` (the 307-character "Each `pipeline.roots[]` element is EITHER ..." paragraph). NOT a verbatim move: de-duplication of equivalent guidance already in the destinations; the ledger records it as such | `apply_combined_proposal` | these exact fragments, already present and kept: `propose_pipeline`'s "each root is EITHER an existing caller-owned `sourceId` OR an inline new-source spec" and "may be empty to bind the raw source schema unchanged"; `apply_pipeline_proposal`'s "An inline `csv` source is REJECTED at this apply step" | the tool list; the destinations test asserts each fragment in its tool |

The run-result `rows` preview sentence STAYS in `apply_combined_proposal` (`pipeline-run-response-preview` requires it
in both apply tools' descriptions, and `runCapSeam.test.ts` asserts it for both; C4 is not relaxed).

#### Budget for `apply_combined_proposal` (the one tight source)

Measured from the live description (6,908; the design-gate skeptic's round-2 scratch measurement): remove the
known-keys block (2,249 with separators), the two movable `controls` sentences (566), the per-root paragraph and the
"`pipeline.roots` is a non-empty array (HEL-914) ..." sentence (both replaced by the roots pointer below), and these
provenance texts, exactly: the WHOLE parenthetical "(evaluator-final round 2: the real contract has TWO accepted slots,
not one, but only ONE that produces a real binding — read from CombinedProposalService's flatIsBlessed/configIsBlessed
directly, not guessed)" (its non-provenance half only summarises the three bullets that follow it) and "(HEL-387)".
Keep `STEP_TYPES_PREFIX`, the sentinel bullets, the form-panel sentence, the pre-existing-Output sentence, the
deterministic-apply-path sentence, the whole `Returns ...` sentence (including "exactly one is required if any
dashboard panel uses the sentinel", which no other description carries), the rows sentence, the combined-only controls
sentence and the pipeline-creating insight `reads.outputs` sentence. Measured base after removals: 3,507.

Pointers added back (measured with `node`):
- known keys, 114: "Output `config`: unknown keys are rejected with a 400; the accepted keys per kind are in
  add_output's description." (keeps the literal "rejected with a 400" that `server.descriptions.test.ts` asserts);
- controls, 57: "Panel `controls` rules: see apply_proposal's description.";
- roots, 175: "`pipeline.roots[]` (non-empty) and `pipeline.steps` take the shapes in propose_pipeline's description (an
  inline `csv` root is rejected at apply, see apply_pipeline_proposal)."

Projection: 3,507 + 346 + separators = about 3,856. Each pointer is at most its measured length; the executor may
shorten, never lengthen. If the real result still lands over 3,950, stop and report rather than cutting guidance:
there is no further lever that does not delete a rule.

Each source description gets a short pointer that names the destination tool explicitly (for example "Output `config`:
the accepted keys per kind, aggregation shapes and display formats are in add_output's description; compare in
get_output_history's; conditionalFormats and insight config in update_output's. Unknown keys are rejected with a 400 (every pointer keeps that literal); this tool does
not validate config."). The "on a pipeline-creating call a non-empty insight `reads.outputs` is a 400" sentence stays in
every pipeline-creating and proposal tool (it is specific to them). `STEP_TYPES_PREFIX` stays at the start of every
step-writing tool (mcp-step-type-docs).

Two keep-rules on top of the table: `update_output`'s known-keys pointer SHALL name chart `annotation` explicitly
(mcp-panel-composition-tools requires `update_output` to document it) and SHALL keep the update-path rule "A key
already stored on an Output may be re-sent unchanged." verbatim (it stays in `add_output` too, inside the moved block).
A third: `add_output`'s pointer to `update_output` for the insight config SHALL keep the creation-path clause "Creating
an insight does not render it" (with its "renders on the next real run (`on_run`), the daily pass (`daily`) or
refresh_insight" tail if it fits), since that fact concerns creating an Output.

The allocation above is the plan; the executor measures and may move a block to a different existing Output tool if a
destination would exceed the cap, provided the ledger (D4) records the final destination and the destination test
covers it. Target: every changed description at most 3,950 characters, so a small later edit does not immediately
break the guard.

Text that is pure provenance (ticket ids in parentheses, "evaluator-final round 2: ... read from
CombinedProposalService ... not guessed", "instead of the old singular `pipeline.source`") may be dropped where it
carries no instruction for an agent; each such drop is listed in the ledger as "provenance, not guidance".

Why a sibling description is reachable: every tool description is in the client's tool list; under Claude Code's tool
search a deferred tool's full description is loaded by name (16,384 limit). Each pointer names the tool, so an agent
can find it.

Alternatives considered:
- A new `describe_output_config` tool (mirroring `describe_step_type`), or a new MCP resource. Cleaner, but adds a tool
  or resource, which the driver brief rules out for this change. Recorded for a possible follow-up.
- Putting doc text into `get_output_capabilities`' result. Changes a handler's response shape that existing clients
  and tests parse. Rejected.
- Compressing or paraphrasing the shared blocks in place. Risks silently dropping a rule an agent relies on and
  cannot be verified mechanically. Rejected.

### D3. The guard enumerates the live registry

New `helio-mcp/src/toolDescriptionCap.test.ts` calls `listRegisteredTools()` (the same list a client gets from
`tools/list`), asserts the list has at least 81 tools (the count at authoring time, so a silently unregistered module
fails) and contains tools from several modules (`describe_step_type`, `add_output`, `move_panels`), and that every
tool has a non-empty description, then asserts each
description's length and UTF-8 byte length are at most 4096. Its failure message names every offending tool and its
size, so one run shows the whole picture. No tool names are hard-coded, so a tool added later is covered. The existing
scoped caps (`movePanelsSeam.test.ts`, `readBounds.size.test.ts`, `scheduleTools.test.ts`) stay; they are subsumed but
harmless.

Red first (C12): the guard is committed with its red run (as `.txt` in the change dir) against the untrimmed tools
before any description is trimmed. If the pre-commit hook refuses a commit containing a failing test, the red run
`.txt` is committed alone and the refusal is recorded for the PR. Mutations after green: (a) pad one description
registered in one module past 4096 → red; (b) pad one registered in a different module → red; (c) register a
temporary extra tool with a 5,000-character description → red (proves new tools are covered). Each mutation run is
recorded and reverted.

### D4. Ledger and destination tests

`openspec/changes/cap-mcp-tool-descriptions/moved-guidance.md` lists, per trimmed tool, every moved paragraph, its
destination and the constant it lives in, plus any provenance drops. A new test
(`helio-mcp/src/toolDescriptionDestinations.test.ts`) proves it: for description destinations it reads the registered
tool list and asserts the destination description contains each moved constant verbatim and that each source
description contains a pointer naming a destination tool that exists in the registry; for `describe_step_type` it calls
the registered tool through the in-memory client (`callTool`) for every authorable type, taking the type list from
`shared-test-fixtures/pipeline-steps/step-type-contract.json` (not from `STEP_TYPE_DOCS`' own keys), and asserts the result equals
`STEP_TYPE_DOCS[type]` and, for `compute`, contains `COMPUTE_EXPRESSION_DOC`. Moved blocks are held as named exported
constants so the source and the test share one string. The de-duplicated `pipeline.roots[]` paragraph has no constant;
the test asserts its three named destination fragments (D2 table) literally in `propose_pipeline` and
`apply_pipeline_proposal` through the tool list, and asserts `apply_combined_proposal` names `propose_pipeline`.

Existing description-content tests that assert a moved phrase in a source tool are re-pointed to the destination (same
expectation, new tool), never deleted or loosened; the executor lists each re-pointed assertion.

### D5. Registry minus descriptions is unchanged

A scratch script dumps `listRegisteredTools()` with `description` removed (name, title, inputSchema, outputSchema,
annotations), sorted by name, for the base commit (a detached `git worktree add` of the merge base) and for the head.
The two JSON files and an empty `diff` are committed as evidence in the change dir. The tool-name list is part of that
dump.

### D6. Spec deltas

Requirements that place a moved block in a source tool's description are MODIFIED to place it in the destination and
require the source to point at it (the requirement text is otherwise kept). Drafted: `mcp-output-tools` (compare on
every write tool; known-key set and aggregation shapes; conditionalFormats; insight kind docs),
`pipeline-upsertsource-editor`, `pipeline-union-op`, `pipeline-string-ops-op`, `pipeline-lookup-op` and
`mcp-assert-step-authoring` (each read an op's config shape from `add_pipeline_step`'s description; now
`describe_step_type`), `pipeline-date-bucket-op` (same class), and `pipeline-analyzewithai-editor`,
`pipeline-convertformat-editor`, `pipeline-generatetext-editor` ("the shape documented for the op by
`add_pipeline_step`" becomes "the shape `describe_step_type` documents for the op"). Not needing a delta, by keep-rule: `pipeline-run-response-preview` (rows sentence kept in both
apply tools) and `mcp-panel-composition-tools` (`update_output` keeps naming `annotation`).

openspec refuses a MODIFIED requirement that drops an existing scenario name, so the conditionalFormats scenario keeps
its title "add_output documents the rule shape"; its body now says `add_output` lists the key and documents the rule
shape by pointing at `update_output`, and a separate scenario "update_output documents the rule shape" carries the
full shape. The executor greps every `openspec/specs/**/spec.md` for requirements and
scenarios that read a trimmed tool's description and adds a delta for each one whose text moves; the list goes in the
ledger.

## Risks / Trade-offs

- An agent that does not follow a pointer misses detail it used to see inline → pointers name the tool and say what
  is there; the step-type prefix pattern (HEL-1766) already relies on the same behaviour.
- Splitting the Output config contract across three tools is less tidy than one doc tool → recorded as a possible
  follow-up; the guard keeps any future consolidation honest.
- HEL-1958 will edit `update_dashboard`; this change does not touch it, and the guard will tell HEL-1958 if its edit
  passes the cap.
- Clients other than Claude Code are unmeasured → the byte bound is the conservative hedge.
