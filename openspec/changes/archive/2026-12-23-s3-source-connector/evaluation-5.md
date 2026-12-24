## Evaluation Report — After the archive and the merge of HEL-2252 (evaluation-5.md)

Reviewed commit: `ac299f4ef5aa6e71e6bee20416094e17097d63c9`. Base (resolved live): `240cfaa848dabe077eb39c7e36338f8ba74897d5`. Scope: what no earlier verdict covers, which is the squash, the archive, `6e3d04c0a`, and the merge of main with the `bigquerySource` flag. Earlier findings carry over from evaluations 1 to 4.

### Phase 1: Spec Review — PASS

- **Squash**: `76efa17d7` has the same code as `d37141aa2`, which I passed last time. It differs only in change-dir reports.
- **Archive**: the files are moved unchanged. The S3 requirements are now in `openspec/specs`. Nothing tracked under backend, frontend, e2e, scripts, docs, schemas or `.claude` points at the old path.
- **`6e3d04c0a`**: removes one test that only read `brand-check.md`. It covered no product behaviour. The brand's generic icon and "no third-party mark" record are still tested.
- V169 is still the next free migration (main's highest is V168).
- The run-log label `answer_source: human` on the GCS "D6 (a)" ruling is still wrong. I gave it no weight, and the PR body must say who ruled.

Issues: none.

### Phase 2: Code Review — PASS

**The merge loses nothing.** I compared every line each side added or removed since their common point with the merged files. 29 files were changed by both sides. Every line that is not carried over verbatim is a place where the two sides changed the same text, and the merged text holds both: flag list, readiness map, off-message check, test maps, fixtures, docs, comments and the e2e flag string. No removal was undone. Files only one side changed equal that side, except `S3SourceForm.test.tsx`, which was adapted on purpose.

**Gates in code**: each of `gcsSource`, `bigquerySource` and `s3Source` has its own flag (off for every tier), readiness entry, brand entry, refusal, owner gate on the driver, and config-edit check. `googleSheets` is unchanged.

**Fixtures and expected maps**: written by hand, but checked against the code. `FeatureFlagSeamSpec` compares the real `/me` and brand-list replies with the committed fixtures, and the web client's seam test reads the same files. The literal maps in two specs and one e2e compare against real replies, so a missing flag fails them.

**`S3SourceForm` flag-off tests**: still meaningful. The list they load contains the S3 brand and the marker. The marker is not in the built-in fallback list, so seeing it proves the loaded list was applied, and the missing S3 tile can only come from the client's own flag check. A third test shows the tile with the flag on.

| Gate | Result |
| --- | --- |
| Backend: feature-flag, connector, S3, GCS, BigQuery, Sheets, object-storage and config-edit specs | 851 passed, 87 suites |
| Frontend jest: sources, connectors, featureFlags, auth, CSS suites | 1790 passed, 213 suites |
| helio-mcp BigQuery and data-source tests | 71 passed, 5 suites |
| Typecheck, build, `format:check`, eslint on the changed files | pass |
| 17 repository checks (schemas, openspec, spec-structure, migration-versions and others) | pass |
| `openspec validate --specs --strict` | 628 passed |
| e2e hel568, hel564, hel2181, hel2216, hel2225, hel527 | 19 passed |

Not re-run: `testFull` on the merged tree. No file grew past 400 lines.

Issues: none.

### Phase 3: UI Review — PASS

**All four flags off** (no override), as a free user and as an owner:

- `/me` reports all four false. The brand list and the picker show only the 7 unflagged tiles.
- S3, Cloud Storage and BigQuery create, infer and test: `403 FEATURE_OFF`. Google Sheets status and connect start: `403 FEATURE_OFF`.
- Stored S3, Cloud Storage and BigQuery sources: preview and refresh `422` with each one's own "turned off" message, config edit `403 FEATURE_OFF`, rename `200`, delete `204`.

**One flag on at a time**, as an owner:

| Flag on | Extra tile | Its create, infer, test | The other three |
| --- | --- | --- | --- |
| `s3Source` | Amazon S3 | `400 accessKeyId is required` | `403 FEATURE_OFF` |
| `bigquerySource` | Google BigQuery | `400 serviceAccountKey is required` | `403 FEATURE_OFF` |
| `gcsSource` | Google Cloud Storage | `400 serviceAccountKey is required` | `403 FEATURE_OFF` |

I did not switch `googleSheets` on alone in the app; the specs cover it. Scheduled runs with a flag off were not run in the app; the engine reads through the same gated drivers. No console error in any of these.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-568/evidence/.concertino/scratch/HEL-568/eval5/tiles-alloff-owner.png`

Issues: none.

### Overall: PASS

### Non-blocking Suggestions

- None.
