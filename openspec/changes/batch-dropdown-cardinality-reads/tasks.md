## Standing Constraints

- [C1] Assertions about which ids/keys the bound-parameter cardinality batch reads inspect the actual keys (recording
  repository or parameter capture), never SQL text search

## 1. Baseline (before any code change)

- [x] 1.1 Verify which dropdown outcomes the HEL-2081 goldens already cover; record in an evidence file
- [x] 1.2 Add the D5 golden seed and caller matrix (new golden files only, HEL-2081 goldens untouched); generate on the
  unchanged resolver; commit with a green run transcript (.txt)
- [x] 1.3 Add the 4- and 8-dropdown seeds to `PanelListStatementCountSpec` (D6); record and commit the red run (.txt)
- [x] 1.4 Add the repository equivalence spec skeleton for the batch read (D1 cases), red before the method exists

## 2. Batch the reads

- [x] 2.1 Add `distinctValueCountsCapped` (D1) in a new file, system context, bound parameters only, dedup
- [x] 2.2 Refactor `OutputControlsValidator` so one eligibility decision takes either count source (D2); write path unchanged
- [x] 2.3 Resolver: collect keys from live resolved panels, one batch read, pure orphan classification (D3)
- [x] 2.4 Pin the measured counts (4 and 8 equal; 12/24-panel test updated); class comment base/head counts

## 3. Evidence

- [x] 3.1 Golden (old and new), count, repository equivalence, PanelListOutputKind, PanelListUndecodableKind,
  PanelOutputAccessSeam, ShareTokenPublicAccess, HEL-1863 standing and OutputControlsValidator/panel control specs green
- [x] 3.2 Mutations D7 1-4 each red (D7.4 via a recording NodeSnapshotRepository or bound-parameter capture, never SQL
  text search; D7.5 key-set assertion green) against its named spec, recorded as .txt
- [x] 3.3 EXPLAIN (ANALYZE, BUFFERS) on a padded `node_snapshots` (D8), recorded; no Seq Scan on node_snapshots
- [x] 3.4 Record the pool/context of the batch read and the before/after counts in evidence
- [x] 3.5 Dated correction note in the HEL-2081 archived evidence file (D9)
