# HEL-1012: Allow a per-source row cap instead of one global MaxRunRows = 1000

## Description

`InProcessPipelineEngine.MaxRunRows = 1000` (now `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala:117`) is a single global constant. HEL-861 deliberately defined it exactly once so the engine and `CreateSourceEnvelope.build` could not drift; that property stays.

One number serves sources with very different shapes. A 12-row roster source and an 11,000-row reference dictionary are both capped at 1000. Motivating case (HEL-857): a lookup over Sleeper's player dictionary (~11,000 players, one 14.6 MB document) would silently cover under 10% of players under a 1000-row cap.

This ticket gives the operator a way to raise the ceiling where it is safe. It is not about hiding truncation, not a blanket increase, and not a step toward unbounded runs.

Limits named by the ticket (re-validated 2026-12-02, see `.concertino/runs/HEL-1012/evidence/premise-validation.md`):

- Browser rendering: table panels now virtualize above 150 rows (HEL-458 Done; `DataGrid variant="full"`). Grid-level virtualization (HEL-506) is still open.
- Cloud Run 1Gi / 1 CPU / concurrency 80 / max-instances 2 (`infra/deploy-backend.sh:125-129`). Every real run is now bounded by HEL-1660 `RunLimits` (100,000 rows per node, 2.6M live cells, 3.9M post-walk cells).
- `node_snapshots.data` is JSONB per node per run.
- Agent workspace context has a 200 KB budget (HEL-865); `get_output_rows` pages at most 500 rows per call.
- The cap applies only to `rest_api` and `sql` reads; other kinds are uncapped.

## Scope

1. Allow a per-source cap that overrides the default, bounded by a hard ceiling well below anything that threatens the above. The default stays 1000.
2. Keep the single-definition property: the effective cap is derived in one place, never re-literalled at a call site.
3. Truncation reporting works against the effective cap, not the default: `truncatedReads` says what limit was actually applied (live run result and persisted run record).
4. Decide deliberately where the override lives (source config vs an operator-level setting) and record the reasoning. This is an owner decision, raised as an escalation before design.

## Acceptance criteria

- [ ] A source can be configured with a cap above 1000 and a run against it returns more than 1000 rows.
- [ ] A source with no override still caps at exactly 1000, verified, not assumed.
- [ ] No configuration can exceed the hard ceiling; attempting it fails loudly (400 with a message) rather than clamping silently.
- [ ] `truncatedReads` reports the effective cap for that source, and a run truncated at an overridden cap is distinguishable from one truncated at the default.
- [ ] Mutation-proven, red arm confirmed reachable first: remove the override plumbing and show the over-1000 test goes red.
- [ ] The single-definition property is preserved: grep shows no new `1000` literal.

## Notes

- Raising a cap without virtualization moves the failure to a frozen browser tab. Whether to gate the ceiling on virtualization is decided in the owner escalation (HEL-458 has since landed for table panels).
- Schema contract changes (`schemas/sources/*`, `schemas/pipelines/pipeline-run-record.schema.json`) ship in the same PR, with a seam test.
- Related: HEL-458, HEL-506, HEL-920, HEL-552, HEL-557, HEL-869, HEL-1013, HEL-1133.
