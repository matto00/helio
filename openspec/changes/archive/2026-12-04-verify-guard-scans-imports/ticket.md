# HEL-1950: helio-mcp: verifyPayloads guard should also scan scripts/verifySupport.ts

## Description

origin_kind: followup
origin_ticket: HEL-1945

HEL-1945 split `helio-mcp/scripts/verify.ts` and moved its read checks into `helio-mcp/scripts/verifySupport.ts`. The
`verifyPayloads.test.ts` guard still scans only `verify.ts`. A write call added to `verifySupport.ts` later would not
be caught.

## Acceptance criteria

- `verifyPayloads.test.ts` scans `verifySupport.ts` as well as `verify.ts`. A better option is to scan every module that
  `verify.ts` imports from `scripts/`, so the next split cannot reopen the gap.
- Mutation proof: add a write call to `verifySupport.ts`. The guard must go red, and must pass again once the call is
  removed.

## Driver brief (claims verified at Setup; see premise-validation evidence)

- Take the better option: derive the scanned set from `verify.ts`'s own relative imports under `scripts/`,
  transitively, not a hard-coded list. Fail the guard if the derived set is empty or misses `verify.ts` itself.
- Mutation 1: a write call in `verifySupport.ts` turns the guard red, green again once removed.
- Mutation 2: a new `scripts/` module imported by `verify.ts` that makes a write call turns the guard red.
- Label the test as a guard proven failable by mutation. Test-only change (plus any helper the test needs); no change
  to `verify.ts` behaviour or any tool.
