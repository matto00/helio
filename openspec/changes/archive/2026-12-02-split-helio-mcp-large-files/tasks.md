## Standing Constraints

- [C1] Read `openspec/changes/split-helio-mcp-large-files/driver-brief.md` before starting; every constraint in it
  binds (no .env reads, quoted heredocs, no pkill/pgrep, jest 3 workers + nice -n 19, Bash timeout 600000, scratch only
  in the main checkout's `.concertino/scratch/HEL-1945/`, no deploy/release/sync, no session link).
- [C2] Structure only: code moves verbatim (design D2). A bug found while splitting is reported for follow-up
  triage, never fixed inline.
- [C3] Name-pinned guards are never edited and never blinded: no new file contains "credential"
  (case-insensitive); every allow-listed file keeps at least one; `buildOutputSummariesByPipeline` stays in
  `context.ts`; `/api/` templates of `contextBudgetFixture.ts` stay there; verify write calls stay in `verify.ts`;
  `create_csv_data_source` + the connector tools (write.ts 239-353) and `update_panel_appearance` (751-779) stay
  inline in `write.ts` (`csvDataSourceSchema.test.ts`, `chartTypeDescriptions.test.ts`). If a split cannot satisfy a
  guard, stop and escalate.
- [C4] Base evidence (surface dump, jest JSON, export lists) is captured BEFORE any source edit.
- [C5] Before splitting each file, re-run the name-based-read search (design Context, last paragraph) for that file;
  a block read by name stays where it is. Line counts are measured from real ranges, never assumed.

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci`; make sure helio-mcp's own `node_modules` is installed (its own
      `npm ci` if missing).
- [x] 1.2 Re-measure `git ls-files 'helio-mcp/*.ts' | xargs wc -l` -> `evidence/line-counts-before.txt`.
- [x] 1.3 Write `helio-mcp/scripts/dumpToolSurface.ts` (design D9.1); run it -> `evidence/surface-base.json`.
- [x] 1.4 Root jest JSON for `helio-mcp/` -> `evidence/jest-base-summary.txt` (per-file counts, total) and
      `evidence/jest-base-names.txt` (sorted full names).
- [x] 1.5 Resolved exported-name lists of the 8 split production files -> `evidence/exports-base.txt`.
- [x] 1.6 Module-level state inventory of the 8 production files -> `evidence/module-state.txt`.
- [x] 1.7 `grep -rliI credential helio-mcp/src | sort` -> `evidence/credential-files-base.txt`.
- [x] 1.8 Commit (dump script + base evidence).

## 2. Production splits (design D3-D7)

- [x] 2.0 Per file, re-run the name-based-read search (C5) and record hits in `evidence/name-pins.txt`.
- [x] 2.1 `types.ts` -> `apiTypes/*.ts` + facade.
- [x] 2.2 `helioApi.ts` -> `helioApi/*.ts` segment chain + facade.
- [x] 2.3 `tools/write.ts` -> contiguous `write<Area>.ts` registrars + `writeResult.ts` + facade.
- [x] 2.4 `context.ts` -> `contextBudget.ts`, `contextAgent.ts`, `contextPipelineDetails.ts` + facade.
- [x] 2.5 `tools/outputs.ts`, `oauth/provider.ts`, `contextBudgetFixture.ts`, `scripts/verify.ts`.
- [x] 2.6 After each file: typecheck, the surface dump diff, and that file's tests; commit per file or per group.

## 3. Test splits (design D8)

- [x] 3.1 Split the 8 over-limit test files along `describe` blocks; shared helpers to `src/testing/` per D8.

## 4. Head evidence and gates (design D9)

- [x] 4.1 Surface dump at head; `diff` vs base empty -> `evidence/surface-diff.txt`; red: one mutated description
      -> non-empty diff `evidence/surface-red.txt`, reverted.
- [x] 4.2 Root jest JSON at head; totals and name multisets equal -> `evidence/jest-head-*.txt`,
      `evidence/jest-compare.txt`.
- [x] 4.3 Exported-name lists at head equal base -> `evidence/exports-compare.txt`.
- [x] 4.4 Pinned mutations (a)-(d) with predicted killers -> `evidence/mutation-<x>.txt`, reverted.
- [x] 4.5 Guards: `CredentialSurfaceEnumerationSpec` (sbt testOnly, -J-Xmx3g, nice), node-root-encoding check +
      selftest, credential file list equal to base.
- [x] 4.5a D6 cycle load-safety in both import orders -> `evidence/context-cycle.txt`.
- [x] 4.6 Typecheck, root lint, golden diff empty, line counts after (nothing > 400) -> `evidence/line-counts-after.txt`.
- [x] 4.7 Write `files-modified.md`; commit.
