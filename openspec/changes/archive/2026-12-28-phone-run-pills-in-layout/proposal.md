## Why

On the phone pipeline page the Dry run and Run pipeline pills are positioned over the scrolling tab body. "Read a sample" of a source billed
per read scrolls under them, so a tap that misses by a few pixels starts a dry run, which reads the billed source. The two billed source
kinds stay behind flags until this is fixed.

## What Changes

- The phone action bar takes part in the page's layout: the tab body ends where the bar begins, so nothing in the body can pass under a pill,
  at any scroll position, width or tab. The pills stay where they are on screen, above the glass nav.
- The measured-height plumbing that only cleared the end of the scroll (`--pipeline-mobile-actions-h`) is removed.
- On phones the status strip ("wasn't updated automatically", truncation notice) scrolls with the tab body, so short screens keep room for the list.
- Two helio-mcp tool descriptions name Snowflake next to BigQuery as billed per read.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pipeline-detail-mobile-layout`: the run pills no longer lie over the tab body; the clearance requirement becomes "never overlaps".

## Impact

`frontend/src/features/pipelines/ui/mobile/` (CSS and `MobilePipelineActions.tsx`), `DESIGN.md` (phone pipeline entry), one e2e spec
extended, `helio-mcp/src/tools/read.ts` and `outputs.ts` (text). No backend change, no migration, no flag change, no MCP deploy.
