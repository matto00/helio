## Standing Constraints

- [C1] No implicit format, implicit object or trait `extends` clause moves or changes; protocol trait bodies byte-identical to base
- [C2] AssistantProposalToolSchemas public tool text byte-identical, pinned by a golden fixture generated from the base (merge-base) tree, never the head
- [C3] ApiRoutes constructor, public members, logger names, route tree text and val evaluation order identical to base; nothing becomes lazy/def or is constructed twice
- [C4] Before/after `sbt testFull` shards: identical full-name and (name, outcome) multisets except the added golden suite
- [C5] A defect found while splitting becomes a follow-up triage escalation, never an inline fix; never write the parent epic's id
- [C6] Every test or script that reads a split file as text (schema-drift scripts, OutputKindDriftSpec, frontend/helio-mcp drift guards, stepNarrowing Registry parse) either still finds its declaration in the same file or is re-pointed in this PR with a committed red-by-mutation proof that it is still live

## 1. Backend: baseline

- [x] 1.1 Re-measure the eight files at the base; commit `evidence/line-counts-before.txt`
- [x] 1.2 Full `sbt testFull` in exact-partition shards at the base; commit names, (name, outcome), per-suite counts
- [x] 1.3 Record base val evaluation order of ApiRoutes and every logger/`getClass` use; grep and record top-level implicits outside traits

## 2. Backend: splits

- [x] 2.1 Golden spec + base-generated fixture for AssistantProposalToolSchemas; commit red mutation runs as `.txt`
- [x] 2.2 Split AssistantProposalToolSchemas into package-private helper objects (D3)
- [x] 2.3 Re-point check-schema-drift (exactly-once over the file set) and OutputKindDriftSpec; commit red mutation runs (D3, C6)
- [x] 2.4 Move case classes/companions out of DataSourceProtocol, PipelineAnalyzeProtocol, PipelineStepProtocol, PipelineProtocol (D1)
- [x] 2.5 Split model.scala by group keeping PanelType/OutputKind/DataFieldType; move PipelineStepKind to its own file (D2)
- [x] 2.6 Move ApiRoutes wiring into private[api] holders and the route tree into ApiRoutesTree (D4); record JsonProtocols statelessness grep
- [x] 2.7 Update README/comment pointers; add the golden suite's row to `test-suite-weights.tsv`

## 3. Tests: proof

- [x] 3.1 Re-run the same shards; commit empty name and (name, outcome) diffs (golden suite the only addition)
- [x] 3.2 Commit verbatim/line-multiset checks, trait-body diffs, route-tree diff and init-order equality (`evidence/split-method.txt`)
- [x] 3.3 `check:scala-quality`, `check:schemas` (+selftest), frontend drift-guard and seam jest, `npm --prefix helio-mcp test`, pre-commit hook green
- [x] 3.4 e2e smoke on lane servers with a lane-private DB
- [x] 3.5 Commit `evidence/line-counts-after.txt`: every touched or new file <= 400 lines
- [x] 3.6 Merge origin/main before the final gate; regenerate the golden fixture from the new base and re-run affected proof

## Notes (executor, cycle 1)

- 3.6: origin/main had no new commits touching the split files at the final gate (`git log HEAD..origin/main` empty), so the golden fixture (generated from the base tree af2a9bbea) needed no regeneration.
- Deviation from D3: `AssistantProposalToolSchemas` is a trait (not an object) mixed into `AssistantProtocol`; the helper objects are `AssistantProposal{Dashboard,Pipeline,PatchSet}Schemas` plus `AssistantProposalSchemaSupport` (shared `enumSchema`), and the two Insight reads docs are forwarded from the trait so `AssistantProtocol.Insight*ReadsDoc` keeps its path.
- Deviation from D4: three wiring holders (Core, Pipeline, Service) rather than two; `ApiRoutesCoreWiring` keeps `ec`/`mat`/`transportFor` verbatim, the other holders and the tree re-declare `ec` (typed) and `mat` from the same `system`.
- Cycle 2: the helper objects and their shared vals are `private[assistant]` as D3 says (nothing outside the assistant package references them; compiled). The trait itself keeps its base modifier `private[protocols]`. Pointers in `PipelineStep.scala` (NodeRef) and `api/package.scala` (InferredFieldResponse) updated; the change dir's `ticket.md` no longer names the parent epic id (`evidence/parent-id-zero-hit.txt`).
