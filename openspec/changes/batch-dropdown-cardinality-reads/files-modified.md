- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotCardinalityOps.scala` — new: `CardinalityKey` and `distinctValueCountsCapped` (one bound-array LATERAL statement, system context)
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala` — mixes in the new ops trait
- `backend/src/main/scala/com/helio/services/pipelines/OutputFilterCapability.scala` — `cardinalityKey`, `eqInVerdict`, `CardinalityCapPlusOne`; `eqInEligibleColumn` now built on them (same behaviour)
- `backend/src/main/scala/com/helio/services/panels/OutputControlsValidator.scala` — `controlEligible` takes the count source; adds `isOrphanedWith`, `cardinalityKeysFor`, `cardinalityCounts`; write path unchanged
- `backend/src/main/scala/com/helio/api/routes/dashboards/PublicPanelListResolver.scala` — one batched cardinality read per request, pure orphan classification
- `backend/src/test/scala/com/helio/testsupport/PanelListCardinalityWorld.scala` — new deterministic dropdown-cardinality golden world
- `backend/src/test/scala/com/helio/api/routes/dashboards/PanelListCardinalityGoldenSpec.scala` — new goldens spec (15 goldens in `backend/src/test/resources/hel2091-dropdown-cardinality-golden/`)
- `backend/src/test/resources/hel2091-dropdown-cardinality-golden/c1-grants-anonymous.golden`,
  `c1-grants-creator-editor.golden`, `c1-grants-owner.golden`, `c1-grants-share.golden`, `c1-grants-viewer.golden`,
  `c2-public-anonymous.golden`, `c2-public-share.golden`, `c3-revoked-anonymous.golden`, `c3-revoked-owner.golden`,
  `c3-revoked-revoked-creator.golden`, `c3-revoked-share.golden`, `c3-revoked-viewer.golden`,
  `c4-stranger-stranger.golden`, `c5-public-stranger-anonymous.golden`, `c5-public-stranger-stranger.golden`
  — the 15 new goldens, captured on the unchanged resolver (caf46d510)
- `backend/src/test/scala/com/helio/api/routes/dashboards/PanelListCardinalityKeysSpec.scala` — new: actual key set of the batch via a recording repository (C1)
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotCardinalityBatchSpec.scala` — new: batch equals per-key read for every node case
- `backend/src/test/scala/com/helio/api/routes/dashboards/PanelListStatementCountSpec.scala` — 4 and 8 dropdown pins (equal), new counts, base/head comment
- `openspec/changes/archive/2026-12-11-batch-panel-list-reads/evidence-3-4-pool-and-residual.md` — dated correction note appended (original text untouched)
- `openspec/changes/batch-dropdown-cardinality-reads/` — change artifacts and evidence-*.txt
