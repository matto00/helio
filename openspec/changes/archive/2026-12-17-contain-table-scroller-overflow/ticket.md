# HEL-1026: PipelineListTable has the same latent horizontal-overflow leak connectors had

## Description

Follow-up from HEL-1022. Currently recorded only as a code comment (`ConnectorsPage.css`), which is the wrong place for a known defect — filing it properly.

### Background

On connectors, `overflow-x: auto` on the table's scroll container was **not** sufficient to stop the table's intrinsic width from leaking into `main.app-content`'s scrollable-overflow calculation. A `position: static` box with non-visible overflow can still contribute its descendants' preferred width to an ancestor's intrinsic size, and `table-layout: auto` is exactly the case that triggers it.

Measured before the fix, at 430px:

```
main.app-content  clientWidth 430  scrollWidth 1141  → scrollLeft settled at 711
```

The whole page dragged 711px sideways into an empty gutter. Fixed by giving the scroll container `position: relative`, which establishes its own containing block. Verified: `scrollWidth` 1141 → 430, and reverting the fix restored 1141.

### The issue

`PipelineListTable`'s scroll container has the same structure and lacks the same `position: relative`. It has not been observed leaking — pipelines' columns are narrower, so it may simply not overflow enough at tested widths — but the mechanism is identical and it is one wide column away from the same bug.

## Acceptance criteria

* Determine whether `PipelineListTable` (and `SourceListTable`, same pattern) actually leaks at narrow widths with realistic wide content, measuring `main.app-content`'s `scrollWidth` vs `clientWidth` — not `document.documentElement`, which does not scroll here and is what made this class of bug pass review the first time.
* Apply the containment fix wherever the mechanism applies, rather than only where a leak is currently visible.
* Add a guard that would catch a recurrence at any of the shared table call sites.
* Remove the code comment in `ConnectorsPage.css` that currently stands in for this ticket.

## Premise validation (orchestrator, 2026-12-17)

Persisted at `.concertino/runs/HEL-1026/evidence/premise-validation.md` (main checkout). Summary: HEL-2078 (611952caa, 2026-12-12) already gave `.pipeline-list-table__scroll` and `.source-list-table__scroll` `position: relative`, and `e2e/hel2078-folder-header-pinned.spec.ts` asserts `main` horizontal overflow is 0 at 390 px for sources/pipelines/connectors (both themes). Still open: measurement at 375/390/430 with wide content, the remaining static table scrollers (`.ui-data-grid`, `.message-turn__table-scroll`, `.add-source-modal__table-wrap`), a mutation-proven guard covering every shared table call site, and the stale ConnectorsPage.css comment. HEL-2078's 1585 route tour is vertical-only.

## Driver brief (binding, summarised)

`/home/matt/Development/helio/.concertino/scratch/driver/prompts/p1026.txt`. Key: validate premise first, commit raw measurements; if a guard already exists prove it catches a reintroduced leak by mutation rather than duplicating it; keep the connectors change to CSS containment + comment removal (HEL-1025 runs concurrently on connectors UI); no migration; follow DESIGN.md, check the running app in both themes with StrictMode on; red first with mutations, committed raw output; fix-in-PR for file length/lint.
