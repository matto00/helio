## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: `0af16f0df8d12d7b71afa03f38d7b243b323407a`. The base, `790fe00d66e92e196b963a2f8d52114c40564de3`, was
resolved live with `resolve-review-base.sh`. Cycle-2 delta: `8d7d1fd43..0af16f0df`.

### Phase 1: Spec Review — PASS

Cycle-1 change request 2 (lane constraint C12) is resolved.
- The red run and the m1-m4 transcripts are now committed under
  `openspec/changes/refused-insight-refresh-answer/evidence/`, with a new `m4-left-but-launch-cycle2.txt`.
- `red-run.txt` is byte-identical (`cmp`) to the run-dir copy reviewed in cycle 1.
- It still shows 6 failed. Its stack trace runs through `InsightRenderService.renderGuarded` at
  `InsightRenderService.scala:198`, a method the fix deletes, so the content itself proves the run was against
  pre-fix code.

The cycle-1 Phase 1 findings on the ACs and on design D1-D5 still hold. The cycle-2 delta changes no behaviour (see
Phase 2).

### Phase 2: Code Review — PASS

Cycle-1 change request 1 (the Forbidden-producer guard) is resolved.
- `ViewerRefusal` is now a single `private val ViewerRefusal: ServiceError = ServiceError.Forbidden(...)` in the
  companion object, used by both the admission arm and the render-start arm.
- `grep -c "ServiceError.Forbidden"` on the file returns 1, so the pinned count of 1 holds.
- The comment in `ExistenceNotLeakedRoutesSpec.scala` (next to the `InsightRenderService.scala` entry) is extended for
  HEL-1897.
- Behaviour is unchanged: the arms return the same value they built before.
- The import is now alphabetical (`WriteAccess` last).

The suggestion that the observer fire exactly once is adopted. The spec adds a per-Output `AtomicInteger` counter in the
observer and asserts `firedCount(fx.insight) shouldBe 1` after the 500 ms window
(`InsightRefreshGrantRecheckSpec.scala:88`). `m4-left-but-launch-cycle2.txt` fails 4 of 4 refusal cases with
"2 was not equal to 1" at line 87 of the mutated file, so the new assertion is what catches a wrongly launched render.

Gates I ran myself on the lane DB (`DATABASE_URL=...helio_hel1897 DB_USER=matt`, `nice -n 19`, `sbt -J-Xmx3g`).
Transcripts are in `/home/matt/Development/helio/.concertino/scratch/HEL-1897/eval2/`.

| Shard | Spec files | Result |
| ----- | ---------- | ------ |
| 1 | InsightRefreshGrantRecheckSpec, InsightRenderServiceSpec, OutputInsightReadServiceShapeSpec, InsightRendererSpec, InsightInputAdaptersSpec, ExistenceNotLeakedRoutesSpec, AssistantInsightNoRenderSpec | 7 suites, 129/129 green |
| 2 | PipelineSchedulerServiceInsightPassSpec, OutputInsightRoleAndRefreshRoutesSpec, OutputInsightRoutesSpec, AskPinRealRouteSpec, InsightSeamSpec | 5 suites, 28/28 green |

Static checks: `check:scala-quality` clean, `check:schemas` clean, and `prettier --check` clean on CLAUDE.md, the schema
and the change dir. No `frontend/**` files changed. I did not run the full `sbt testFull`: the shards cover every test
file that references `InsightRenderService`, plus the source-scanning guard that caught cycle 1.

Issues: none.

### Phase 3: UI Review — N/A

Same reasoning as cycle 1:
- The only trigger is a description-only `schemas/**` edit, and no frontend file changed.
- The new behaviour is reachable only in a race between admission and render start, which the UI cannot drive.
- The response shapes are unchanged, and the real-route specs are green.

### Overall: PASS

### Non-blocking Suggestions

- `InsightRenderService.scala` is about 400 lines. Mention the CONTRIBUTING.md split proposal in the PR description.
