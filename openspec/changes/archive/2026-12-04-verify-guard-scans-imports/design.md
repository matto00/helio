## Context

See proposal.md - Why. Current state at base 9b18f1835:

- `helio-mcp/scripts/verifyPayloads.test.ts`, describe "verify.ts only makes write calls that have a checked payload",
  reads `verify.ts` only and flags every `name: "<tool>"` literal not matching `^(list_|get_|analyze_)`.
- `verify.ts` imports `./verifyFixtures.js`, `./verifyPayloads.js`, `./verifySupport.js`; `verifySupport.ts` imports
  `./rateLimitRetry.js`. The other three import nothing relative. Transitive set: verify, verifyFixtures,
  verifyPayloads, verifySupport, rateLimitRetry.
- `verifyPayloads.ts` holds `name: "create_pipeline"` etc. by design (the drift-checked builders). `verifySupport.ts`'s
  literals are all reads. Today no scanned module (excluding the builders) has an unchecked write literal.
- Tests run under the root `jest.config.cjs` (ts-jest), `__dirname` is available (the current test already uses it).

## Goals / Non-Goals

**Goals:** scan set derived from the source, transitive, self-checking against a vacuous pass; red-first mutation proof.

**Non-Goals:** resolving bare/package imports, `src/` modules, dynamic `import()`, or REST `fetch` calls.

## Decisions

1. **Derive the set by walking relative import specifiers from `verify.ts`.** Parse `from "./x.js"` (and
   `import "./x.js"`, multi-line `import {...} from "./x.js"`, `export ... from "./x.js"`) with a regex over the file
   text; map `.js` to the sibling `.ts`; keep only files that resolve inside `helio-mcp/scripts/`; BFS with a visited
   set. Type-only imports (`import type`) are included too — harmless, and simpler than distinguishing them.
   Alternative: the TypeScript compiler API (`ts.preProcessFile`). Rejected as heavier than needed; the regex is
   guarded by the non-vacuous assertions in Decision 3 and by mutation 2 below, which proves it discovers a new module.
   A specifier that cannot be resolved to an existing `.ts` file fails the test (no silent skip).
2. **Exempt exactly the builder module** `verifyPayloads.ts` from the literal scan, by name, with a comment saying why.
   The drift `CALLS` cases and the "lists every exported builder" test already bind its literals to the real tools.
3. **Non-vacuous assertions:** a test asserts the derived set contains `verify.ts`, is non-empty, and contains
   `verifySupport.ts` (the ticket's named gap) — so a parser that finds nothing, or only the entry file, goes red.
4. **Failure message names module and tool:** the scan collects `"<file>: <tool>"` strings and expects `[]`, so a red
   run says where the unchecked call is.
5. **Keep "calls every exported payload builder" on `verify.ts`** text only — builders are called from the entry
   script; widening it is not needed.
6. **Helper placement:** the walk lives in the test file if it keeps the file under ~400 lines (138 today); otherwise in
   a small `scripts/verifyImportGraph.ts` test helper. Either way no runtime module imports it.

## Proof plan (C12, guard style)

- Red evidence committed as `.txt` under the change dir's `evidence/` (or `.concertino/runs/HEL-1950/evidence/`):
  - Mutation 1: add a `callToolRetrying(client, { name: "create_dashboard", ... })`-shaped write literal to
    `verifySupport.ts` → guard red naming `verifySupport.ts: create_dashboard`; remove → green.
  - Mutation 2: add `scripts/verifyMutantWrite.ts` with a write literal, imported by `verify.ts` → red; remove → green.
  - Pre-change red: with mutation 1 applied against the ORIGINAL test, the guard stays green (demonstrates the gap).
- Mutations are never committed; only their transcripts are.

## Risks / Trade-offs

- [Regex misses an import form] → Decision 3's assertions plus mutation 2; an unresolvable specifier fails loudly.
- [Future legitimate write literal outside builders] → intended red: route it through a checked builder.

## Planner Notes

- Self-approved: exempting `verifyPayloads.ts` by name (ticket's literal wording would red-flag the builders).
- Self-approved: spec delta modifies `mcp-verify-harness` by adding scenarios; no requirement text changed.
