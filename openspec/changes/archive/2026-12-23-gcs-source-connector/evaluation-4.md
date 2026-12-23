## Evaluation Report — Cycle 4 (evaluation-4.md)

**Commit reviewed:** HEAD `8df2a97baafc5a570617e0ad63b7cdb51e5659e5` (PR #1570). The PR is made of three commits:
- 6b99a7fcf: the squash
- bbda52941: the archive of the change into `openspec/changes/archive/2026-12-23-gcs-source-connector/`
- 8df2a97ba: the hel2181 spec fix

**Since my last PASS:** the previous PASS (evaluation-3) was on `a1ea601c7`. origin/main has since moved to 3d483a317 (HEL-2248). That commit is not merged into this branch.

**PR CI on 8df2a97ba:** it was pending when I checked (26 pending, 0 failed), so it is not counted as evidence here.

**Raw output:** `/home/matt/Development/helio/.concertino/scratch/HEL-564/eval4/`.

### Verification

1. **Squash and archive changed no code.**
   - `git diff a1ea601c7 8df2a97ba -- . ':!openspec'` touches exactly one file: `e2e/hel2181-add-source-brand-tiles.spec.ts`.
   - Every other difference is under `openspec/`. The change directory moved into `archive/`, and the spec deltas were applied to `openspec/specs/`.
   - So the backend, frontend and schema code is byte-identical to the code evaluation-3 verified. Its cycle-3 gate results still apply: full `sbt testFull` with 0 failed, jest, build, typecheck, format and check:schemas.
2. **The hel2181 fix does not weaken the spec; it is stricter.**
   - The old assertion was `toHaveCount(9)`, which turned red on PR CI because the owner now sees the gcs tile.
   - The new spec asserts `toHaveCount(10)`. It also adds an exact assertion: `getByRole("radio", { name: "Google Cloud Storage" })).toHaveCount(1)`.
   - The total is still exact, and the new tile is named, so a wrong tile set fails too.
   - The arrow-key, focus and connector-brands/connector-types assertions are unchanged.
   - The 390 px test loops over every radio, so it now also checks that the gcs tile is visible at phone width in both themes.
   - The only other edit is the header comment, which now names both flags.
3. **I searched e2e/ for any other owner-user tile or brand enumeration.**
   - **Tile counts:** `toHaveCount` on a radio, tile or brand appears only in hel2181 (fixed), hel564 and hel2216. hel564 and hel2216 assert that one named tile is absent (count 0) for a free user, so they are unaffected.
   - **Brand list endpoint:** `/api/connector-brands` appears only in hel2181 and hel2216, and neither counts the list.
   - **`/me` features:** the only exact match on the features object is hel2216, which was updated in cycle 1 to include `gcsSource`.
   - **Owner-tier users:** the only users raised to the owner tier are those from `registerSheetsOwner` and `setUserTierForTest(..., "owner")`. The specs using them are hel564, hel2181, hel2216, hel514-*, hel2225, hel2227 and hel1575-switch-measurement.
     - Of those, only hel564, hel2181, hel2216, hel514-*, hel2225 and hel527 open the Add source picker.
     - hel1575 and hel2227 never open the picker.
   - **Other uses of "owner":** the many `"owner"` labels in other specs (`newActor(browser, "owner")`, `label: "owner"`) name a resource-owner role on a free or beta user. They are not the owner tier, so those users never see the gcs tile.
   - **The 23 specs that open the picker as non-owners:** they cannot see the gcs tile, because the flag is on for the owner tier only on the e2e backend.
   - **Positional assumptions:** no spec relies on tile position after Google BigQuery. hel2181's arrows move CSV → Manual → SQL, and hel2010 selects `/SQL/` by name.
4. **I reran hel2181 myself, with the other picker specs that use owner-tier users.**
   - **Specs run (16 tests):** `hel2181-add-source-brand-tiles`, `hel564-gcs-source`, `hel2216-feature-flag-sheets-tile`, `hel2225-add-source-row-cap-notice` and `hel527-bigquery-source`. Result: **16 passed**.
   - **Setup:** dev project, 2 workers, lane DB `helio_hel564`, and a lane backend from `e2e-backend.sh lane-start` with `googleSheets=owner;gcsSource=owner`, which is what CI uses.
   - **Output:** `eval4/e2e.txt`.
   - **Servers:** I started them with `start-servers.sh` and stopped them with `stop-servers.sh`. Both ports no longer answer.
   - **Executor's run:** its separate run of 8 picker/brand files (39 tests) at `/home/matt/Development/helio/.concertino/scratch/HEL-564/c5-e2e.txt` also reports 39 passed. My hel514-* coverage relies on it.
5. **Hooks (CON-185):** 8df2a97ba was committed with `-n`, and its message says so: only the rendered-scripts eslint failed (CON-313). It is an e2e-only edit, and I ran eslint on it in effect through the passing Playwright compile. The cycle-3 eslint run on changed files was clean.

### Phase 1: Spec Review — PASS
Issues: none. The archive applied the spec deltas, including `openspec/specs/gcs-source-connector/spec.md`. The non-retired constraints C1–C5 are unchanged; no code changed.

### Phase 2: Code Review — PASS
Issues: none. The only code change is the e2e fix, which makes the test stricter.

### Phase 3: UI Review — PASS
Issues: none. The owner-tier picker shows 10 tiles, including Google Cloud Storage. Arrow-key focus is unchanged. The 390 px layout has no sideways scroll with the extra tile, in both themes.

### Overall: PASS

### Non-blocking Suggestions
- **Merge origin/main before merging the PR.** origin/main is now at 3d483a317, which is HEL-2248 and touches the same-hash CPU probes. Merging it may also bear on the `SourceSameHashRequestRoutesSpec` → `DataSourceRoutesRowsAppendSpec` order dependence (see evaluation-2/3).
- **Watch PR CI on 8df2a97ba until it finishes.** It was still pending when this report was written.
