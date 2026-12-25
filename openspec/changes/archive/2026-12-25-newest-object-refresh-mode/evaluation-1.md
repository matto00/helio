## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: 3e5daf030078f7c58a83af386a6094c90f571004 against base 6f3ac786c (resolved live).

### Phase 1: Spec Review — PASS
Issues: none

- One rule on every path. `ObjectSelection.latest` is the only newest pick. `select` (infer, create, refresh, preview, sample, run) and `first` (connection test) both call it, for both vendors; the vendor code only parses the time.
- No older object is read. `latest` has no early stop. A token on the 10th page gives `NewestNotCertain`, also with no match so far. A counted match with no valid time gives `NoWriteTime`. Format, size and name errors on the pick fail the read, and nothing selects a second object. The read is pinned to the listed generation or ETag, so a 404 or 412 fails it.
- `same` mode is unchanged: the same filter, order check, `want` limit, bounds and texts run through the shared page walk. Stored configs re-encode byte for byte. One narrow difference, stated in design D3: an S3 entry with two `LastModified` elements is now refused in a union too.
- Where the key appears: only `FetchOutcome.newestObject`, which `objectPreview` alone turns into output, behind `findByIdOwned`. The run path does not read it. Tests check errors, run history, sample and `com.helio` logs.
- No migration, no flag default change, no config edit added. Skill, schemas, helio-mcp type, README and spec deltas match the code. `openspec validate --strict` passes.

### Phase 2: Code Review — PASS
Issues: none

Gates, run fresh by me at the reviewed SHA:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, frontend build | exit 0 |
| `npm --prefix frontend test` | 1382 suites, 13831 tests passed |
| check: schemas, openspec, spec-structure, scala-quality, tokens, e2e-types, helio-mcp-types, e2e-user-cleanup, e2e-evidence-paths, e2e-guard-boot-wait, no-credential-leak, test-temp-dir-hygiene, api-url-guard | exit 0 |
| backend `domain.engine` (not run by the executor) | 2168 passed, 0 failed |
| backend `domain.connectors`, `model`, `steps`, `api.protocols`, `api.routes.sources`, `spark` | 3642 passed, 0 failed |
| backend `services.sources`, `services.pipelines` | 1881 passed, 0 failed |
| backend remaining `domain`, `infrastructure`, `services`, `api` packages (5 shards) | 1972, 1749, 1341, 1187, 1514 passed, 0 failed |

- The backend suite ran as `testOnly` package shards that together cover every test package, not as one `testFull`. sbt served some unchanged suites from its cache. One shard first hit my own 590 s limit because my pattern was too wide; the corrected shard passed.
- Not run: the root (non-frontend) jest suite and the `:selftest` hook steps.
- I did not re-run the five mutations. Their committed outputs show each one failing the tests that name the behaviour.
- `useSourcePreview` keeps the old behaviour for csv, dataset, REST and unsupported kinds: same calls, texts, error classification, and rows kept during a reload. The intended change is that rows clear on a source switch and a late answer is dropped. The removed private `labelForKind` was identical to the shared one.
- No touched source file is over 400 lines.

### Phase 3: UI Review — PASS
Issues: none

- Playwright on port 6019 with the lane database: hel587, hel583 and hel564 passed; hel568, hel2010, hel2034-add-source and hel2034-button-groups passed (18). Two earlier runs failed only because I had started the backend without the owner-tier feature flags these specs need.
- The e2e stubs the preview answer. No browser test reads a bucket end to end; the backend specs cover that against loopback fakes.
- Real backend, no stub: create with `newest` and no `objectMatch`, with an unknown mode, and with a numeric mode each answer 400 with a clear message.
- Real backend, preview of a source that cannot be read: a 422 shows as "Amazon S3 read failed" with Retry. The loading skeleton shows. The only console errors were the browser's own lines for those 422 answers.
- Form at 1440, 1100, 768 and 320 px: no sideways overflow, and both selects work by keyboard and have names. Screenshots at 1280 and 390 px, light and dark, show no breakage.

### Overall: PASS

### Non-blocking Suggestions
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`, comment above the preview errors: "both clear together in handlePreview" now describes `useSourcePreview`; name the hook.
- `schemas/sources/{gcs,s3}-source-response.schema.json`: the top-level `description` still says a source with `objectMatch` is every matching object; add "or only the newest".
