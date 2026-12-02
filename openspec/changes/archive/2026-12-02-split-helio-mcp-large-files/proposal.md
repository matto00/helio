## Why

Sixteen tracked `helio-mcp/` `.ts` files are over CONTRIBUTING.md's ~400-line limit at base 933101537 (the ticket's
15 was measured at 7b07fac3d). HEL-1944 clears that backlog area by area; helio-mcp is wave 1.

## What Changes

- Split the 8 production/script files (`types.ts`, `helioApi.ts`, `tools/write.ts`, `context.ts`,
  `contextBudgetFixture.ts`, `scripts/verify.ts`, `tools/outputs.ts`, `oauth/provider.ts`) into cohesive modules.
  Each original file keeps its path and its full export list (re-exports), so no importer and no `jest.mock` path
  changes.
- Split the 8 test files (`context.test.ts`, `tools/pipelinesHandlers.test.ts`, `tools/outputsHandlers.test.ts`,
  `server.test.ts`, `helioApi.test.ts`, `httpClient.test.ts`, `tools/insightSurface.test.ts`,
  `tools/scheduleTools.test.ts`) along `describe` blocks into sibling `<name>.<topic>.test.ts` files.
- Add `helio-mcp/scripts/dumpToolSurface.ts`, a small script that prints the registered MCP tool/resource/prompt
  surface as JSON, so the "byte-identical surface" claim is checked mechanically (here and in later waves).
- Every tracked `helio-mcp/` `.ts` file ends at or under 400 lines.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor: no requirement changes, so `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: `helio-mcp/src/**`, `helio-mcp/scripts/**` only. No backend, frontend, schema or golden-file change.
- Tool surface (names, descriptions, input schemas, order), resources and prompts: unchanged, proven by an empty diff
  of the dump at base and head.
- Test count: identical total and identical multiset of full test names before and after.

## Non-goals

- No behaviour change, no bug fix (a bug found while splitting is raised as a follow-up triage escalation).
- No dedupe of the per-file `jsonResult`/`guarded` helpers that already exist in several tool modules.
- No edit to a guard that scans files by name (`CredentialSurfaceEnumerationSpec`, `requestPathGuard.test.ts`,
  `verifyPayloads.test.ts`, `scripts/check-node-root-encoding.ts.mjs`); the split is shaped around them instead.
- No MCP deploy, no release.
