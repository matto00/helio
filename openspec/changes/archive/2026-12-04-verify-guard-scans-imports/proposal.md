## Why

The verify harness's "no unchecked write call" guard reads only `helio-mcp/scripts/verify.ts`. HEL-1945 moved the read
checks into `scripts/verifySupport.ts`, so a write-tool call added there (or in any later split-out module) would ship
with no drift-checked payload and the guard would stay green.

## What Changes

- The guard in `helio-mcp/scripts/verifyPayloads.test.ts` scans every module `verify.ts` reaches through relative
  imports under `scripts/`, found transitively from `verify.ts`'s own import statements, not a hard-coded list.
- The payload-builder module (`verifyPayloads.ts`) stays exempt from the literal scan: its write-tool literals are the
  checked payloads the drift cases already drive through the real tools.
- The guard fails if the derived set is empty or does not contain `verify.ts`, so a broken import parser cannot pass
  vacuously.
- Red-first mutation evidence: a write call in `verifySupport.ts`, and a new imported module making one, each turn the
  guard red.

## Capabilities

### New Capabilities

### Modified Capabilities

- `mcp-verify-harness`: the "new write call without a checked payload" scenario covers every harness module the entry
  script imports, not just the entry script.

## Non-goals

- No change to `verify.ts`'s runtime behaviour, any payload, or any MCP tool.
- Direct REST calls (`verifyFixtures.ts` token minting and teardown) are not MCP tool calls and stay out of this guard.
- Modules outside `helio-mcp/scripts/` (packages, `src/`) are not scanned.

## Impact

- `helio-mcp/scripts/verifyPayloads.test.ts` (test-only), plus a small test helper if the import walk needs one.
