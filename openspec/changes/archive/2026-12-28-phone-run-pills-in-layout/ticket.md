# HEL-2308: Phone pipeline page: the floating "Dry run" button covers part of "Read a sample"

## Description

At 390 px, on a pipeline with a joined Snowflake or BigQuery source, the floating "Dry run" button covers part of the "Read a sample" button. A tap that lands wrong starts a dry run, which also reads the billed source. Found while testing matto00/helio#1599.

This must be fixed before `snowflakeSource` or `bigquerySource` is turned on. Both are off, so nobody can hit it today.

Small, in the same area: two helio-mcp tool texts name only BigQuery as a source that costs money per read. Add Snowflake.

## Acceptance criteria

- At 390 px and the smallest supported width, no part of "Read a sample" is under a floating button, in any scroll position where it can be tapped.
- A test fails if they overlap again.
- The two helio-mcp tool texts name BigQuery and Snowflake.

origin_kind: followup
origin_ticket: HEL-2288
