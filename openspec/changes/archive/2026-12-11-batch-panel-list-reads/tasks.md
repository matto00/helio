## Standing Constraints

### Backend

## 1. Baseline (before any code change)

- [x] 1.1 Attribute every statement `PanelListStatementCountSpec` counts on current main, by SQL text (evidence file)
- [x] 1.2 Write the golden access-matrix spec (D6) on the NOBYPASSRLS harness; confirm the role is NOBYPASSRLS; seed shows
  non-null dataAsOf, non-empty orphanedControlIds, removed and revoked-creator Output panels (no unbound Output panel can
  be stored: V94 `panels_output_kind_requires_output_id`)
- [x] 1.5 Add the batch id-set assertion (D7 mutation 2) with a standing-removed panel in the seed
- [x] 1.3 Generate golden bodies from the unchanged resolver and commit them with the spec and a run transcript
- [x] 1.4 Add the 24-panel second seed to the count spec; record its red run (count grows with panels) as .txt and commit

## 2. Batch the reads

- [x] 2.1 Read live bound Outputs with one `findByIdsInternal`, then their pipelines with one `findByIdsInternal` (D1)
- [x] 2.2 Make `resolveDataAsOf` / `resolveOrphanedControlIds` pure over the maps, every `None` branch kept (D2)
- [x] 2.3 Pin the new measured count for both seeds; update the class comment with base and head counts

### Tests

## 3. Evidence

- [x] 3.1 Golden spec green on the batched resolver; full count, golden, PanelListOutputKind, PanelListUndecodableKind,
  PanelOutputAccessSeam, ShareTokenPublicAccess and HEL-1863 standing specs green
- [x] 3.2 Mutations D7 1-4 (per-panel read, unfiltered id set, wrong pipeline key + empty orphans, golden byte) each red
  against its named spec, recorded as .txt
- [x] 3.3 EXPLAIN (ANALYZE, BUFFERS) of both batch statements on padded tables (D8), recorded in the change dir
- [x] 3.4 Record which pool each batched read uses, and the dropdown residual count, in evidence
