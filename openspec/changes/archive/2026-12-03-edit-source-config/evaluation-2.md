## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `ef57165d3d3add18a1704b5d17e0a526f0b1546b`, a single commit on top of `b7ea7a05b` (cycle 1, evaluation-1.md). The base was
re-resolved live: `a6aaa3a5434628d069f3dea78f8ea367d15b85fa`. HEAD did not move during the review. Scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1907/eval2/`.

This cycle's diff covers 5 code files: PatchSetProtocol.scala, SourceConfigEditService.scala, useEditSourceSettings.ts,
EditSourceSettings.tsx and EditSourceSettings.test.tsx. It also touches mutations.txt, the source-config-edit spec and evaluation-1.md.

### Gates (run fresh by the evaluator, scoped to this diff)

| Gate | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| Frontend `typecheck` | exit 0 |
| Root `jest` (includes helio-mcp) | 1259 tests passed |
| Frontend `jest --maxWorkers=3` (full) | 1004 suites, 11326 tests passed (+1: the new CR1 test) |
| `npm --prefix frontend run build` | exit 0 |
| `check:schemas`, `check:openspec`, `check:scala-quality` | exit 0 |
| `sbt testOnly`: `services.sources.*`, `SourceConfigEditRoutesSpec`, `api.protocols.patchsets.*`, `api.routes.sources.*` | 743 passed, 0 failed |
| `sbt testOnly`: `services.patchsets.*`, `services.refinements.*`, `RowCapRunSpec`, `PipelineProposal*` | 493 passed, 0 failed |
| e2e on the lane ports and lane DB: `hel1907-edit-source-settings` and `hel1628-source-sample-label` | 4/4 passed |

I did not re-run the full 10 `sbt testFull` shards. In cycle 1 they were green across the whole suite at `b7ea7a05b`, apart from the known
RowCapRunSpec flake, which passed on re-run. Since then the backend changes are:
- A doc comment moved inside PatchSetProtocol.scala, with no behaviour change.
- SourceConfigEditService.scala now takes its formats from `DataSourceProtocol` instead of declaring its own. Both are `jsonFormat15` and
  `jsonFormat8` of the same payload case classes.

The suites that exercise both files (sources, routes, patch-set protocol and services, refinements, the real-ApiRoutes seam with its
fixture-equality and schema checks) all ran green above.

### Cycle-1 change requests

1. **CR1 (rebase after a saved fetchError): resolved.**
   - `useEditSourceSettings.rebase(saved)` re-initialises the form from the saved source and clears the touched set.
   - EditSourceSettings.tsx calls it only when the save returned `fetchError`; without one the form closes as before.
   - The new test "treats a saved edit as the new baseline ..." covers the exact sequence I found in cycle 1.
   - Independent mutation in a throwaway detached worktree (since removed): replacing `form.rebase(result.source)` with a no-op made that
     test fail (1 failed, 43 passed).
   - Live re-probe: after a fetchError endpoint save, a row-cap-only save showed no confirm and sent exactly `{"config":{"rowCap":2500}}`.
     The network log has exactly two PATCHes. Evidence:
     `/home/matt/Development/helio/.concertino/runs/HEL-1907/evidence/.concertino/scratch/HEL-1907/eval2/cr1-reprobe.txt`
   - The `patchMock.mockReset()` added to both `beforeEach` blocks is a sound test-isolation fix: a `mockResolvedValueOnce` left over from
     one test could otherwise leak into the next.
2. **CR2 (refinement scenario wording): resolved.** specs/source-config-edit/spec.md now states the actual behaviour, which
   PatchSetDataSourceNameOnlySpec asserts: a refusal that names `config`, and other keys refused without being echoed.
3. **CR3 (misplaced doc): resolved.** PatchSetProtocol.scala: `editFormat`'s scaladoc now sits directly above `implicit val editFormat`, and
   the HEL-1907 doc sits above `dataSourceNameOnly`.

### Suggestions from cycle 1

- **Reuse of create's payload formats: taken.** `private object Formats extends DataSourceProtocol` in SourceConfigEditService.scala. An edit
  now decodes a config with the same `restApiConfigPayloadFormat` and `sqlSourceConfigPayloadFormat` instances that create's request
  protocol uses. Instantiating the protocol trait privately for two vals is a little heavy, but correct (the trait is self-contained).
- **Making `configEdit` required: declined, and the decline is acceptable.** It was a non-blocking suggestion. Production wires
  `Some(sourceService.configEdit)` (ApiRoutes.scala:1055), and the real-ApiRoutes SourceConfigEditRoutesSpec goes red if that wiring is
  lost (executor mutation 8 proves this seam is failable). The remaining cost is an unreachable branch in SourceConfigEditRoutes.scala, not
  a behaviour risk.

### Phase 1: Spec Review — PASS
Issues: none. Every ticket acceptance criterion and the HEL-1962 fold-in still hold (verified in cycle 1; this diff does not touch them).
Constraints C1-C6 are honoured. The planning artifacts now match the implementation, including CR2.

### Phase 2: Code Review — PASS
Issues: none. The new code is small, typed (`rebase(saved: RestSource | SqlSource)`, with the type narrowed at the call site), uses tokens
only (no CSS change), adds no dead code, and its new test fails when the fix is mutated away.

### Phase 3: UI Review — PASS
Issues: none. The HEL-1907 live e2e passed and so did the CR1 live re-probe. No console warnings or errors appeared during the flow. The
layout and breakpoints were checked in cycle 1, and this diff changes no markup or CSS.

Every resource I created was deleted by exact id: source `793decea-181f-485d-a860-ed4d2d165286`, connector
`cafcc887-3d9e-4f80-9bde-5b5006127393`, and user `078fccd1-df73-492e-a1ef-5d079340eacd` (via `buildUserDeleteSql`). I stopped the servers
with stop-servers.sh.

### Overall: PASS

### Non-blocking Suggestions
- The cycle-1 judgment items are still for the skeptic:
  - the danger-toned ConfirmInline used for "Save and re-read";
  - the connector shown as a raw UUID in the REST form.
- These cycle-1 type and placement suggestions still stand:
  - `SourceConfigPatch = Record<string, unknown>`;
  - `IntegerField` living in RestReadLimitsField.tsx.
