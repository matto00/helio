## Standing Constraints

- [C1] Every route spec for a direct SQL read must also assert no connection was attempted during the claim wait: assert sqlResolveHost calls equal EXACTLY the spec's stated validation-time count (0 refresh/preview/infer/analyze; 1 per validateSqlCreate on create, config edit, inline dry runs and create), or count connect attempts at a seam validation never touches; status+message alone cannot discriminate the claim (amended design round 3)

## 1. Tests (red first; commit the red run as .txt before implementation)

- [x] 1.1 Route specs, injected small pool held full + short budget (finish < 5 s): refresh, source preview, SQL infer, analyze-proposal answer 503 + `Retry-After` + `SourceRowsBusyMessage`, discriminator per C1, nothing held after
- [x] 1.2 Shape specs, same setup: `POST /api/sources` (SQL) and config edit save and carry the busy message as `fetchError`, no connection attempted
- [x] 1.3 Residual specs (spec delta scenarios): proposal validate (silent 200 and the fieldMapping 400), proposal apply (201 blocked), `POST /api/pipelines` (saved, empty schema, no message), patch-set preview; discriminator per C1
- [x] 1.4 Real-bound spec: SQL refresh via a bound server over `SourcePreviewRoutes` + seamed `SourceService` (not ApiRoutes), pool held full at the real 10 s budget, 503 before 20 s
- [x] 1.5 Guards (labelled): inventory scan per design D6 (match rule; allowed set rows 1-8 + `EngineSourceLoadOps` fetchPooled; red under one added call); connection test unaffected by a full pool
- [x] 1.6 Run the new specs red, per spec, and commit the output as `.txt` under the change's `evidence/`
- [x] 1.7 Apply skeptic-design-4.md's six notes: guard strips comments and compares per-pair counts (red in an allowed file and a new file); record the real resolve delta per spec (+2 on pooled paths); 1.4 carries the C1 discriminator; a named mutation for the connection-test guard; config-edit spec changes `query`

## 2. Backend

- [x] 2.1 `SqlConnectorDriver`: own-unit pool and budget factory from a defaulted `SqlRowsClaim` (design D2); HEL-1987 C1 unchanged; `fetch` kept
- [x] 2.2 SQL overload for `CreateSourceEnvelope`; `SourceService` seam `sqlRowsClaim` passed on every design D1 row 1-7 call (analyze falls back to the default when `sourceService` is null)
- [x] 2.3 Keep every touched file under ~400 lines (split in this PR if it grows past)
- [x] 2.4 CLAUDE.md per-source read-limits paragraph: the direct SQL callers' claim and the residuals (D1 row 8, D3, D4, D5)

## 3. Verification

- [x] 3.1 Mutations recorded red: no claim in the own-unit branch; injected pool ignored (claim on `shared`)
- [x] 3.2 New specs green; `SourceRowsDeadlockSpec`, `SourceRowsRefusalSpec`, `SourceRowsSqlSpec`, `SourceRowsRunSpec`, HEL-1964 route specs and the HEL-1864 SQL specs green
- [x] 3.3 Backend shards of `testFull` green, each under the Bash timeout
