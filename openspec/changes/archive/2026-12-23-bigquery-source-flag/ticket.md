# HEL-2252: Put the BigQuery source behind a bigquerySource feature flag, off for every tier

## Description

Owner decision, 2026-12-23: flag BigQuery before the next release (v0.10.5). The release is held until this merges and
the owner is back on 2026-12-27.

HEL-527 shipped the BigQuery source before feature flags existed (HEL-2216), so it is live for every user. It has never
read a real BigQuery project. Google Sheets (`googleSheets`) and GCS (`gcsSource`) already ship flagged off.

Priority: High. (The text comes from the ticket as relayed by the driver: this lane has no Linear tool.)

## Acceptance Criteria

1. A `bigquerySource` flag exists in `FeatureFlags.scala`, off for every tier, following `docs/feature-flags.md`.
2. It gates the BigQuery tile, create, infer, test, config edit and every read, exactly as `gcsSource` does.
3. Existing BigQuery sources and their data are kept. A read with the flag off is refused with a curated message.
4. The flag has a readiness check, if one is needed.
5. The MCP create and update tools respect the flag.
6. Tests are red first for each gated path.
7. No migration.

## Owner and driver constraints

- Copy the `gcsSource` pattern (HEL-564, PR #1570). No second mechanism.
- Deleting and renaming an existing BigQuery source keep working with the flag off.
- With the flag off, a scheduled run fails cleanly and never overwrites a stored result.
- The MCP server is not deployed. No production access, release or deploy.
- Existing BigQuery tests turn the flag on explicitly through test support. No assertion is loosened.
- A mutation that removes one gate must fail a test.
