## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Reviewed commit `8023d3cd4573cd5d49f901be4102e269a46291fe`. Scope, as asked: the edit to `e2e/hel1566-chart-entrance.spec.ts` since
evaluation-2.md passed `ecc4f0071`.

### Phase 1: Spec Review — PASS
- The product code is unchanged: `git diff ecc4f0071 HEAD` is empty for `frontend`, `backend`, `schemas`, `e2e/support` and this
  ticket's other specs. Against main, this spec is the only file added to the reviewed set, besides the archived change and the
  synced `pipeline-run-sse` spec. The CI and image-build files in the range come from main (HEL-2278) and were not reviewed.

### Phase 2: Code Review — PASS

**Does the test still prove its claim?** Yes. The five loads, the sampler, the "saw it grow" check, the "never drops back" check and
every timeout are unchanged. The reset sits between two loads and does not touch the page. The executor's mutation output shows
the assertion failing on a chart drawn twice; it fails at load 0, and the later loads run the same code.

**Is the reset used as its helper intends?** Yes. It goes through `page.request` with the page's own session.
- With the route (`e2e-backend.sh lane-start`, no model key): 3 of 3, 31 to 33 s each.
- Without it (`start-servers.sh`): 1 of 1 in 1.7 min, through the helper's 62 s wait, inside the test's 240 s. The executor had
  only read this path; it has now been run.
- Under CI a missing route fails the test instead of waiting (read in the helper).

**Are the counts honest?** Yes: 72 before the reset and 77 after it, in every run, target 90.
- Seeding goes through the `request` fixture, which the page counter does not see, so wrapping it is needed. Without that the
  "before" number would be too low.
- Leaving out the register call is right: it has no session, and `apiRequestCounter` excludes the same path for the same reason.
- Each side is asserted as a total, not as a 60 s window, which is the stricter reading. The reset call is counted in "after".
- The fixture wrapper does not record response statuses, so the "no 429" check covers only the page's requests. The gap is
  harmless: seeding falls in the "before" total, which must stay at 90 or less.

**Gates:** `lint`, `format:check`, `check:e2e-types`, `check:e2e-user-cleanup`, `check:e2e-evidence-paths`,
`check:e2e-guard-boot-wait`, `check:api-url-guard`, `check:openspec`, `check:spec-structure` and
`check:no-e2e-test-hooks-in-deploy` all exit 0. The root jest suite passes. The frontend jest suite and build were not repeated,
because no frontend file changed.

### Phase 3: UI Review — N/A
No UI file changed since evaluation-2.md. Servers stopped.

### Overall: PASS

### Non-blocking Suggestions
- `countFixtureCalls` and its `UNCHARGED` path repeat part of `e2e/support/apiRequestCounter.ts` (`UNCHARGED_PATHS`, the `fetch`
  wrapper). If a second spec needs to count the `request` fixture, move it there. Not worth a round now.
