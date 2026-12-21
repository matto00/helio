## Evaluation Report — Cycle 9 (evaluation-9.md)

Reviewed head `bf6d9af314deb6e9a1ccb43c14ead15081b4d3de`. Diff `4a78cce58..bf6d9af31`. It has three commits:

- `8055349b2`: text and a guard test.
- `a75766d73`: a merge of origin/main `d8260a947` (HEL-2211 and the follow-ups policy).
- `bf6d9af31`: a comment only.

The review base (`resolve-review-base.sh`) is `d8260a947`. CONSTRAINTS: none.

Evidence (persisted):

- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval9/c9-eval-e2e.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval9/c9-eval-sbt.txt`

### Phase 1: Spec Review — PASS

1. **evaluation-8 non-blocking items 1 to 3 are done.**
   - **The 16,777,216 bound** (name characters times rows read) is now stated in four places: the MCP description
     (`googleSheetsSource.ts`), `docs/google-sheets-tool.md`, and both spec deltas. The bounds guard test asserts it.
   - **"Off in production"** is now stated in the api-contract HEL-492 line, the connectors README, the helio-mcp README
     and `google-sheets-tool.md`.
   - **The MCP no-grant note** now says that Connect may answer "not available yet" and that the user then cannot connect.
   - **The late-create behaviour** is now design `D6a` plus a spec scenario, "A create that ends after the user left the
     form". Both match the code I reviewed in cycle 8.
2. **Merge `a75766d73`.**
   - No conflict (checked with `--remerge-diff`).
   - Of the files main changed, only the api-contract skill and the connectors README differ from main at HEAD. A word diff
     shows the only main text missing is what this branch replaced on purpose, the same as in cycle 8.
   - Every added line of HEL-2211 in those two files is present at HEAD.
   - `RestRowShape.scala` is unchanged since `4a78cce58`.
   - `SourceReadLimits.scala` changed only in BigQuery and busy-message text. Every Sheets bound is unmoved:
     `DefaultRowCap` 1000 (`:14`), `MaxResponseBytesCeiling` 16 MiB (`:20`), `MaxJsonValues` 750000 (`:23`),
     `MaxHeaderColumns` 1000 (`:139`), `MaxHeaderNameChars` 1000 (`:142`), `MaxSameHashNames` 8 (`:145`). The guard test's
     refreshed line comments (`bf6d9af31`) match these lines.
3. `git diff origin/main -- .github/workflows/cd-backend.yml` is empty. `openspec validate --strict` passes. There is no
   frontend or e2e change since `4a78cce58`.

### Phase 2: Code Review — PASS

Gates I ran myself:

| Gate | Result |
| --- | --- |
| `npm --prefix frontend run typecheck` | exit 0 |
| `npm run format:check` | exit 0 |
| `eslint --max-warnings 0` on 69 changed files | exit 0 |
| helio-mcp jest | 128 suites, 1338 tests passed |
| Targeted sbt on the merged tree: `FlattenedNameBoundPreviewSpec`, `GoogleSheetsSourceFlowSpec`, `ConnectorBrandRegistrySpec`, `HeaderRowLimitRoutesSpec`, `RestRowShapeLimitsSpec`, `GoogleSheetsConnectorRoutesSpec`, `ConnectorAuthShapeSpec`, `CredentialSurfaceEnumerationSpec` | 8 suites, 75 tests, 0 failed |

**Shard logs** (`green-c12-shard-4,5,7,8`):

- Totals: 818 suites, 0 aborted; 10,144 succeeded, 0 failed, 16 canceled (the gated measurement tests). No `FAILED ***` line
  and no `[error]` line.
- Every test class HEL-2211 added or changed appears once:
  - `BigQueryHeldRowsSpec`, `BigQueryReadFlowSpec`, `BigQueryReadHeapSpec`, `BigQueryReadReleaseSpec`,
    `BigQueryReadTotalLimitSpec`, `BigQueryRowEstimateSpec`
  - `LargeReadGateSpec`, `RowCapRunSpec`, `RowCapCreateAndSampleSpec`, `RowCapReadPathsSpec`, `BigQuerySourceServiceSpec`
- Timing rests on mtime: the logs were written after the merge commit and before HEAD. The commits after them change no
  backend file. This depends on file mtimes; my targeted run above is the independent check.

Code checks:

- **Skipped hooks.** `8055349b2` discloses `-n` and the CON-313 reason.
- **File sizes.** The changed files are small: `googleSheetsSource.ts` 86 lines, `google-sheets-tool.md` 13.

### Phase 3: UI Review — PASS

No frontend change since cycle 8, which checked the UI live. With the lane servers up and `GOOGLE_SHEETS_REDIRECT_URI`
unset, I ran these specs with 2 workers: the three `hel514-google-sheets-*` specs, `hel2079-move-focus-lists` and
`hel527-bigquery-source`. 37 passed and 0 failed. The servers were stopped afterwards.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- The shards that were not re-run (1, 2, 3, 6, 9) last ran on the tree before this merge. HEL-2211 touched shared files
  (`SourceReadLimits`, `LargeReadGate`, `EnginePreReadOps`, `SourcePreviewRoutes`). Main's CI covers HEL-2211 itself, and
  my targeted run covers the Sheets and REST-limit specs, so I did not ask for a full rerun. PR CI will be the full check.
