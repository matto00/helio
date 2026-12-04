## Why

Claude Code cuts an MCP tool description at 4096 characters (measured in HEL-1766 from the 2.1.333 binary:
`r.description.length <= 4096`, cut with "… [truncated]"). Eight helio-mcp tool descriptions are longer than that
(re-measured from the registered tool list on main 7856c18dc: add_pipeline_step 25,427; propose_pipeline 8,176;
apply_combined_proposal 6,908; analyze_pipeline_proposal 6,747; create_pipeline 6,347; update_output 6,277;
add_output 6,054; apply_patch_set 5,510), so agents never see the tail of their guidance. Nothing stops the next
description from growing past the cap either: the only caps today are scoped to a handful of named tools.

Most of the excess is the same text pasted into many tools: every per-step-type contract (23,318 characters, already
returned verbatim by `describe_step_type`), the compute-expression grammar (already in `describe_step_type` for
`compute`), and the Output `config` contract (about 2,200 characters, pasted into eight tools).

## What Changes

- Trim every over-cap description to at most 4096 characters by moving duplicated paragraphs to one existing tool
  that owns them, and replacing them in the other tools with a short pointer naming that tool. No guidance is deleted;
  only provenance notes that carry no instruction for an agent (ticket ids, review-round history) may be dropped.
  - Per-step-type contracts and the compute grammar: `describe_step_type` (already returns them).
  - Output `config` contract: split across the Output tools that own it (`add_output`: known keys per kind, aggregation
    shapes, chart/heatmap/histogram/reference-line rules, display formats; `update_output`: `conditionalFormats`,
    insight config, `historyPayloads`; `get_output_history`: `compare` semantics). Every other tool that writes Output
    config points at them.
  - Dashboard panel `controls` rules in `apply_combined_proposal`: already verbatim in `apply_proposal`.
- `apply_pipeline_proposal` (4,075, under the cap) carries the same pasted Output `config` block; it gets the same
  pointer so it does not sit 21 characters under the cap.
- Add a guard test that enumerates EVERY tool the server registers (from the live registry, so a new tool is covered
  automatically) and fails when any description is longer than 4096 characters (JavaScript string length, the unit
  Claude Code measures) or 4096 UTF-8 bytes (a stricter bound for clients that count bytes).
- Add tests that call each destination (the registered tool list for a description destination, the
  `describe_step_type` handler for step contracts) and find every moved paragraph verbatim.
- Tool names, titles, annotations, input schemas and handlers are unchanged; only description strings change.

## Capabilities

### New Capabilities
- `mcp-tool-description-cap`: every registered helio-mcp tool description fits the MCP client description limit,
  guarded by a registry-wide test, and moved guidance stays reachable from a named destination.

### Modified Capabilities
- `mcp-output-tools`: the requirements that place the Output `config` contract, `compare`, `conditionalFormats` and
  insight docs in every config-writing tool's description now place each block in one owning tool's description, with
  every other config-writing tool's description pointing at it.
- `pipeline-upsertsource-editor`, `pipeline-union-op`, `pipeline-string-ops-op`, `pipeline-lookup-op`,
  `pipeline-date-bucket-op`, `mcp-assert-step-authoring`, `pipeline-analyzewithai-editor`,
  `pipeline-convertformat-editor`, `pipeline-generatetext-editor`: each requirement that placed an op's config shape in `add_pipeline_step`'s description
  now reads it from `describe_step_type`.
- Any further capability found in tasks 2.x whose requirement places a moved paragraph in a trimmed tool's
  description.

## Impact

- `helio-mcp/src/tools/*.ts` description strings and shared description constants; new test files under
  `helio-mcp/src/`. Existing description-content tests are re-pointed at the destination, never deleted.
- No backend, frontend, schema or migration change. No change to the published npm package or the hosted MCP
  connector until an owner release/deploy.
- HEL-1958 (Backlog) edits `update_dashboard`'s description; this change does not touch `update_dashboard`, and the
  PR lists every changed description so HEL-1958 can rebase.
