# HEL-1901 mutation results (task 4.7)

Each row: one temporary edit to main code, then the three spec files that carry the guards
(`RestPagingEarlyStopSpec`, `RestPagingEarlyStopRunSpec`, `RestPagingWarningSpec`; the full files). Every mutation turned at least one
guard red; the edit was reverted after each run and the unmutated suites are green (see the delivery gate output).
The driver is `mutate.py` (scratch); outputs were kept in the lane scratch directory.

| # | Mutation | Guard(s) that went red |
|---|----------|------------------------|
| M01 | no probe (`probeUri` always `None`) | 20 tests, among them "probe page two exactly once", every clamp-in-run-history and source-warning case, "send no probe at maxRequests 1 and report inconclusive", "complete at the deadline with page one" |
| M02 | no signal gate (`signalsMorePages` always true) | "stay silent for a missing cursor path with no more-pages signal", "single-page API that omits the key", `signalsMorePages` negatives (6 tests) |
| M03 | no has_more veto | "explicit has_more false vetoes a present cursor key" (unit, loop and run level), `signalsMorePages` veto case |
| M04 | no equal-rows check | "server ignores the page parameter" (loop and run level) |
| M05 | no clear-side guard on `paging_observed_at` | "not clear a warning set by a newer early stop" |
| M06 | no page-one-only check (the check also runs at the end of a later page, on that page's rows) | "legitimately short final page after full pages, with no probe" (loop and run level), "path absent on a page after the first" |
| M07 | `probingPageOne` set on a full page one | "a deadline on page two of a paged read is still the budget error" |
| M08 | present `null`/`""` folded into absent | "present null path is a legitimate end", "present empty-string path", `lookupPath` three-state test |
| M09 | probe `Left` / timeout reported as a clamp | "failing probe returns page one and is inconclusive", "probe never answers", "stay silent when the probe answers 404" |
| M10 | probe sent at `maxRequests` 1 | "send no probe at maxRequests 1 and report inconclusive", "keep the warning when maxRequests 1 means no probe is sent" |
| M11 | `Inconclusive` recorded as `Clean` | "keep the warning when the probe answers 404", "keep the warning when maxRequests 1 means no probe is sent" |

| M12 | guard only on the clear side (a set skips the observation-time guard), the mirror of M05; run by the evaluator | "not resurrect a warning cleared by a newer clean observation" |
| M13 | `PipelineRunPreview.previewStep` applies its sink's observations to the source | all 3 `RestPagingPreviewSpec` tests (preview sets no warning, join secondary, existing warning survives) |
