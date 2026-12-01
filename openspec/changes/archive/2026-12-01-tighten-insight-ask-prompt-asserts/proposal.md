## Why

HEL-1918 showed that an `include` check of a short number against a whole model prompt can be satisfied by text the
check did not mean (random ids, timestamps). Two such positive checks remain: `InsightRendererSpec:75-76` (the retry
prompt includes `rejected` and `'999'`) and `AskDataServiceSpec:254` (the corrective turn includes `99`). They cannot
flake, but they can pass while the retry note is wrong or missing. Separately, `InsightRenderServiceSpec.scala` is 638
lines against CONTRIBUTING's ~250-line source budget (propose a split above ~400).

## What Changes

- `InsightRendererSpec`: assert on the retry note parsed out of the retry prompt (the text between the first prompt's
  instruction and the `<insight_data>` block), and on the retry's data block being unchanged, instead of `include` on
  the whole prompt.
- `AskDataServiceSpec`: assert on the reason list parsed out of the corrective turn, instead of `include("99")` on the
  turn's text.
- A recorded, reverted mutation per check where the old assertion stays green and the new one goes red.
- Split `InsightRenderServiceSpec` into several spec files, each under ~250 lines, sharing one base trait (harness
  lifecycle, `wired`, `amountsRead`). Test bodies are moved byte-for-byte; the test count and names are recorded
  before and after and must match.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (test-only; `skip_specs: true`).

## Non-goals

- No production code change.
- No assertion change in the split beyond moving code; no other `include` checks are rewritten.
- Not touching `InsightRefreshGrantRecheckSpec` (HEL-1916's lane) or the RLS harness grants (HEL-1915's lane).

## Impact

- `backend/src/test/scala/com/helio/services/insights/InsightRendererSpec.scala`
- `backend/src/test/scala/com/helio/services/ask/AskDataServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/insights/InsightRenderServiceSpec.scala` (split into new files in the
  same package)
- Possibly a new shared test helper under `backend/src/test/scala/com/helio/testsupport/`.
