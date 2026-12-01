# HEL-1919: Tighten whole-prompt `include` assertions in insight/ask specs; split InsightRenderServiceSpec (~639 lines)

## Description

origin_kind: followup
origin_ticket: HEL-1918

HEL-1918 found that `InsightRenderServiceSpec` was flaky because it checked a whole model prompt with
`include`/`not include` on short numbers. Random UUIDs in the same prompt sometimes contained those digits. HEL-1918
replaced those checks with exact sets parsed from the prompt's data block.

The same pattern remains in two places. They are positive checks, so they cannot flake, but they could pass by
accident:

* `InsightRendererSpec` around line 76;
* `AskDataServiceSpec` around line 254.

Also, `InsightRenderServiceSpec.scala` is now about 639 lines, over the CONTRIBUTING split guide.

## Acceptance criteria

* Both checks assert on the parsed data (as HEL-1918's `amountsRead` helper does), not on the whole prompt text. A
  mutation shows each can now fail.
* `InsightRenderServiceSpec` is split under the line guide with no test lost (same test count before and after).

## Driver brief additions (2026-12-01)

* A recorded mutation shows each tightened check can now fail where the old assertion stayed green (never commit a
  mutation).
* Record the per-file and total test counts before and after the split (must be equal) and the test names.
* Structural only for the split: any behaviour or assertion change other than the two named checks is out of scope.
* Reuse `amountsRead`, moving it to a shared test helper if needed.
* Evidence of HEL-1918: `openspec/changes/archive/2026-12-01-deterministic-insight-er1-test/`.
* Avoid in-flight sibling lanes' files: do not touch `InsightRefreshGrantRecheckSpec` (HEL-1916) or the RLS test
  harness EXECUTE grants (HEL-1915).

## Agent notes

* Filed overnight by the driver; on the owner's morning pruning list.
