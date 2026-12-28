## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 4b2dbf3fa07ca6c6f3f419d61ef72ff57467abce against live base c0708b141.

### Phase 1: Spec Review — FAIL
- Coverage, the saving and unchanged results: met. The CI figure is still owed at delivery, as measurements.md says.
- design.md D6 ("every comment that says ts-jest judges types is corrected") is not met: 21 helio-mcp files and
  `store.test.ts` now give a wrong end date for the old problem (Change Requests 1 and 2).
- C1 to C3 honoured: neither the hook nor `ci.yml` is edited, no test removed, no dependency added, tree clean.

### Phase 2: Code Review — FAIL

**Is anything Jest used to catch now uncaught? No.**
- Hook: the three checks run on every commit that is not report-only, and that exit covers `openspec/changes/` only.
- CI: all three are plain steps of `frontend`, which `ci-complete` needs. `frontend` and `frontend-jest` have the same
  job condition, so they are skipped together or not at all. `publish-helio-mcp.yml`, the other place Jest runs, also
  runs `check:helio-mcp-types`.
- Strictness: frontend uses the same tsconfig as before; helio-mcp's own is stricter than the root one Jest used
  (`noUncheckedIndexedAccess`); e2e is `strict` too.
- My spot check used other faults than the executor's. Each was refused, then removed, and all three checks are green on
  the clean tree: a wrong prop type and argument count in `frontend/src/test` (TS2322, TS2554), an unchecked index in
  `helio-mcp/src/testing` (TS2532), a type re-exported without `type` in a new `scripts/lib/*.spec.ts` (TS1205).

**Guard test: real and proportionate.** 86 lines, no program built. It went red and named the file when I added a
TypeScript file at the repository root. The recorded mutations are each red on the expected assertion only.

**Gates.** The commit log of HEAD shows the whole hook green, both suites included (frontend 14,195). The gate logs on
c75800a19 agree (1,440 and 14,195). The code diff since then is comments and CONTRIBUTING.md text only. I ran the
three type checks, `lint` and `format:check` again on HEAD: exit 0.

**Evidence supports measurements.md.** Times, totals, the 4 emit differences, all 11 planted errors and the identical
hashes of 79 `vite build` files match the raw files.

**Comments: the new dates are false.** I ran the config that was live before this change (NodeNext, type check on)
against test files that import the modules. A planted type error is reported, so the check was on.

| Import | Before this change |
| --- | --- |
| `write.ts`, `proposal.ts`, `pipelineProposal.ts`, `refinement.ts`, `combinedProposal.ts` | each passes in 5 s, no TS2589, no out of memory |
| `index.ts` | TS1343, so the `server.ts` comment is right |
| frontend `store.ts`, by value | passes, no circular type error |

The base already has tests that do this: `joinStepSeam.test.ts` and `restRateLimitSeam.test.ts` import `write.ts`,
`toolDescriptionDestinations.test.ts` imports `proposal.ts`, `stepTypeDocs.test.ts` imports four of them. The problem had
ended before HEL-2302, so "until HEL-2302" and "while Jest type checked" are wrong. When and why it ended was not
established here (the four proposal modules also pass under the older classic resolution today).
Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval1/eval1-old-import.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval1/eval1-spot.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2302/evidence/.concertino/scratch/HEL-2302/eval1/eval1-store-probe.txt

The comments in `server.ts`, `resourceSearch.test.ts` and `resourceNavigation.types.test.ts` are true.

### Phase 3: UI Review — N/A
No rendered product code changes; `vite build` output is identical (79 hashes compared).

### Overall: FAIL

### Change Requests
1. In these 21 files under `helio-mcp/src/tools/`, remove the claim that the TS2589 / out of memory / "pathologically
   expensive" problem lasted until HEL-2302 or as long as Jest type checked. Say only what is known, for example "was
   pathologically expensive to type-check under Jest when this was split out; it no longer is". Give no end date or cause.
   `assertSchemas.ts:13`, `chartTypeDescriptions.test.ts:6`, `combinedProposalHandlers.test.ts:8`,
   `connectorHandlers.ts:5`, `csvDataSourceSchema.test.ts:39`, `layoutHandlers.test.ts:5`, `outputsHandlers.ts:9`,
   `pipelineProposalHandlers.test.ts:8`, `pipelineProposalHandlers.ts:13`, `pipelineProposalValidation.test.ts:10`,
   `pipelineProposalValidation.ts:10`, `proposal.test.ts:15`, `proposalValidation.ts:8`, `refinementHandlers.test.ts:6`,
   `refinementSchemas.ts:6`, `restDataSourceSchema.ts:5`, `scheduleTools.test.ts:6`, `scheduleTools.ts:5`,
   `updateSchemas.test.ts:12`, `updateSchemas.ts:7`, `write.test.ts:7`.
2. `frontend/src/store/store.test.ts:18-21`: the same fault. Drop "until HEL-2302" and "every other test that touched
   `store.ts` then only did `import type`"; on the base at least ten tests import `store` by value, for example
   `authSlice.test.ts:1`. Say it surfaced when the test was written.
3. `design.md`: correct D6 ("That reason ends here", and the `scheduleTools.ts` sentence) and the second Risk (the
   circular type) to match.

These are comment and document edits only. No heavy check needs a separate rerun beyond the commit hook.

### Non-blocking Suggestions
- `assertSchemas.ts` and `pipelineProposalHandlers.ts` point to `metricSchemas.ts`, which no longer exists. Drop the
  pointer while editing those lines.
- `jest.config.cjs`: "`check:helio-mcp-types` does" leaves out `scripts/lib/rateWindowReset.spec.ts` and
  `e2e/support`, which `check:e2e-types` covers.
