## Why

Agents writing `filter` steps through helio-mcp get wrong data with no error. An unknown operator (`neq`) is stored
and matches nothing; a flat `{field, operator, value}` config is stored and keeps every row; analyze flags neither.
The agents could not find the right shape because `add_pipeline_step`'s description never documents `filter` (or
rename, groupBy, cast, aggregate and the three text ops) and is long enough to be cut by MCP clients.

## What Changes

- `FilterStep` declares its supported operators as one engine-owned set used by the evaluator itself. No `neq` alias:
  the engine has never treated `neq` as `!=`.
- Every step-config write surface rejects a filter config with an unknown operator, a missing operator, or any shape
  other than `{combinator?, conditions?}` (e.g. the flat shape), with the existing strict-rejection status (422) and a
  message that names the field path and echoes no request input except the operator token.
- Stored filter configs that would now be rejected keep loading and running exactly as before. Analyze (stored and
  proposal) reports them as a non-blocking warning; the run gate and scheduler ignore the warning.
- helio-mcp gains a `describe_step_type` tool returning the full config contract for any step type, including the
  full filter contract. `add_pipeline_step` (and the other step-writing tools) shrink to a type list plus a pointer to
  it, kept under the measured client description limit by a test.

## Capabilities

### New Capabilities
- `mcp-step-type-docs`: per-step-type config contract lookup for agents, untruncated, pinned to the backend.

### Modified Capabilities
- `pipeline-step-config-rejection`: filter configs with unknown operators or a non-`{combinator, conditions}` shape
  are rejected on every write surface.
- `pipeline-filter-op`: the supported-operator set is owned by the engine; analyze warns on a stored invalid filter.

## Impact

Backend: `FilterStep`, `AnalyzeSchemaWarnings`, `AssistantStepSchemas` (operator list sourced from the engine).
helio-mcp: `tools/write.ts` and other step-writing tool descriptions, a new step-docs module and tool. Frontend: no
change expected; the filter editor only writes supported operators. No migration.

## Non-goals

- Validating `add_output` chart options (`chartOptions.bar.stacked`); noted as a follow-up candidate.
- Making runs fail or skip on stored invalid filters (would change existing pipelines' behaviour).
- Restoring step configs in concise `get_workspace_context`.
- Deploying helio-mcp (owner's).
