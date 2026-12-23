## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `ba3439f46af60b9c8d4b1849bfa4dce503c53372` (PR #1570). I resolved the review base live with `resolve-review-base.sh` after a
fresh `git fetch origin`: `3d483a317` (HEL-2248), which equals `origin/main`. Raw output is under
`/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/` (the `skf3-*` files).

### What I verified (with evidence)

**1. The squash, archive and merge changed no product code.**
- I rebuilt "the CONFIRMed tree plus today's main" with `git merge-tree --write-tree a1ea601c7 3d483a317`. It merged cleanly, giving tree `56ce169f`.
  `git diff --stat 56ce169f HEAD` lists 30 paths, and every one is one of these:
  - `e2e/hel2181-add-source-brand-tiles.spec.ts` (+3/-2);
  - the change-dir move into `openspec/changes/archive/2026-12-23-gcs-source-connector/`, with the added evaluation-3/-4 and skeptic-final-1/-2 reports;
  - `files-modified.md` removed;
  - spec deltas applied to `openspec/specs/{connector-brands,connector-registry,connector-spi,gcs-source-connector}/spec.md`.
- So backend, frontend, schemas and migrations are byte-identical to a1ea601c7, which skeptic-final-1 and -2 CONFIRMed, merged with main.
- HEL-2248 (`3d483a317`) touches only 6 test files under `backend/src/test` plus its own archive. None of those paths is in this branch's diff
  (`comm -12` of the two file lists is empty).

**2. The applied spec deltas are correct.**
- I read `git diff 3d483a317 HEAD -- openspec/specs/connector-*`. Every existing requirement and kind is kept. Each change adds `gcs`, the
  `object_storage` transport, or the `gcsSource` flag. The counts move from 8 to 9 kinds, and the brand order is now 8 generic brands, then `gcs`,
  then `google_sheets`.
- The spec's tile order matches the running app (item 5).

**3. The hel2181 change does not weaken what it pins.**
- The diff of `8df2a97ba` changes `toHaveCount(9)` to `toHaveCount(10)`, adds `getByRole("radio", { name: "Google Cloud Storage" })).toHaveCount(1)`
  and updates the header comment. The total is still exact and the new tile is pinned by name, so the test is stricter.
- The arrow, focus and `/api/connector-brands`-not-`connector-types` assertions are untouched. The 390 px test iterates every radio, so it now
  also covers the gcs tile.
- 10 is correct: `scripts/e2e-backend.sh:75` runs the e2e backend with `HELIO_FEATURE_FLAGS="googleSheets=owner;gcsSource=owner"`, and the
  live owner picker shows exactly 10 radios (item 5).
- `npx eslint --max-warnings 0` and `prettier --check` on the file both exit 0. I ran them myself: evaluation-4 only claimed eslint passed
  "in effect".

**4. Nothing else assumes the old brand count.**
- `git grep` over `e2e`, `frontend/src` and `backend/src/test` for `toHaveCount/toHaveLength(8|9|10)` on brand, tile or radio finds only:
  - hel2181 (now 10);
  - `AddSourceModal.brands.test.tsx:206,212`, the 8-tile FALLBACK list. It correctly omits both flag-gated brands, and the frontend did not change.
- `hel2216` asserts `/me` features `{ googleSheets, gcsSource }` and Sheets-tile absence only, and passes.
- Backend brand specs (`ConnectorBrandRegistrySpec`, `ConnectorBrandRoutesSpec`) pass (item 6).

**5. UI: the running app in both themes, owner tier, gcsSource on.**
- Setup:
  - Backend: `e2e-backend.sh lane-start` with lane DB `helio_hel564`, `DB_USER`, and `ANTHROPIC_API_KEY` empty.
  - Frontend: `start-servers.sh`, which reused the healthy backend; `assert-phase.sh servers` printed `PASS`.
  - User: a throwaway account raised to owner by exact id, then deleted with `buildUserDeleteSql` by exact id (0 rows remain).
- Dark: the picker shows REST, CSV, Manual, SQL, Text, PDF, Image, BigQuery, Google Cloud Storage, Google Sheets.
  - Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/skf3-picker-dark.png`
- Light, with Google Cloud Storage selected:
  - The generic lucide cloud icon has the same weight, tile size and selected treatment as its siblings.
  - The Bucket, Object path (with helper text) and Format fields use the shared input styling.
  - Screenshot: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/skf3-picker-gcs-light.png`
- The tiles wrap cleanly, with 2 tiles on the third row, and look the same in both themes. This also covers the light picker that skeptic-final-1
  did not capture (its "light" file was dark).

**6. Fresh gates on HEAD.**
- **sbt run.** Command: `nice -n 19 sbt -J-Xmx3g testOnly ...` with the lane DB and `HELIO_TEST_JVM_XMX=2g`.
  - Result: **18 suites, 182 tests, 0 failed**.
  - Suites: GcsConnectorDriverSpec, GcsNoAmbientCredentialsSpec (C3), GcsRegistrationSpec, GcsSourceServiceSpec, GuardedObjectFetchSpec,
    ObjectStorageReadSpec, ObjectTooLargeMarkerSpec, GcsFileSystemSpec (AC10), BigQueryConnectorDriverSpec (shared token extraction),
    ConnectorBrandRegistrySpec, ConnectorBrandRoutesSpec, ConnectorRegistrySpec, ConnectorRoutesSpec, FeatureFlagPayloadConsistencySpec,
    FeatureFlagSheetsRoutesSpec, SourceSameHashRequestRoutesSpec (HEL-2248's changed spec, run on the merged tree), and others.
  - Output: `.../skf3-sbt.txt`
- **Playwright.** Dev project, 2 workers, the backend described in item 5. Specs: `hel2181-add-source-brand-tiles`, `hel564-gcs-source` and
  `hel2216-feature-flag-sheets-tile`. Result: **4 passed**. Output: `.../skf3-e2e.txt`
- I did not re-run the full sbt/jest suites. The product tree is byte-identical to the one evaluation-3 ran them on (full 6-shard sbt, 0 failed;
  full jest), and item 1 proves that by tree diff, not by narrative.

**7. AC/constraint spot re-derivation from code (not narrative).**
- **C3 / AC2.** `GoogleServiceAccountToken.credentials` builds `ServiceAccountCredentials` only from the user's validated key fields, with the
  token URI pinned.
  - `GcsObjectStoreClient` takes `keySource` and `token` for this source only.
  - It does not use the `google-cloud-storage` SDK.
  - `git grep` finds no `GoogleCredentials`, `getApplicationDefault` or `StorageOptions` under `domain/connectors`.
  - The base diff touches nothing under `infrastructure/storage`.
- **AC4.** `Scope` is `devstorage.read_only`. The client issues only two GETs: `?fields=size,generation` and `?alt=media&generation=`.
- **AC5.**
  - `GuardedObjectFetch` reads with `toStrict(timeout, maxBytes)`, so the cap fails while streaming.
  - Metadata is capped at 4096 bytes.
  - 3xx is not followed.
  - A non-2xx body is discarded.
  - The egress guard runs and the connection is pinned to the validated address.
- **C1.**
  - `V168__add_gcs_source_type.sql` is V167's CHECK list plus `'gcs'` and nothing else.
  - On fresh `origin/main` (3d483a317), the migration list stops at V167 and `grep V16[89]` is empty, so **V168 is still free**.
  - It is the only migration in the diff.
- **C4.** The `gcsSource` flag is `off` in production config. The e2e backend turns it on for the owner tier only, as googleSheets does. The free
  user in hel564/hel2216 sees no tile, which re-passed today.
- **C5.** The tile uses a generic icon (screenshots), and `brand-check.md` records the guideline check.

**Cleanup.**
- `stop-servers.sh` printed `STOPPED ports=5996,8903`, and both ports now return 000.
- The worktree is clean.
- I modified no code.

### Verdict: CONFIRM

### Non-blocking notes
- PR CI on ba3439f46 showed only CodeQL pending and one skip when I looked. It is not evidence here. The auditor must still see a green run and
  re-check `git ls-tree origin/main backend/src/main/resources/db/migration/` for V168 right before merging (C1).
- Evaluation-4 says it ran eslint "in effect through the passing Playwright compile", which is not an eslint run. I closed that gap myself (item 3);
  future reports should paste the real command.
