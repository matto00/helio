# HEL-518: Google Sheets: multi-tab, empty cells, mixed types + refresh semantics

## Description

The base Sheets connector (HEL-504) reads a single tab + range and infers columns from the header row. Real sheets are
messier: ragged rows, empty cells, and columns that mix numbers/strings/dates. The Sheets API returns a jagged 2-D
array (trailing empty cells omitted, and a blank cell inside a row sent as `""`). This ticket hardens the read side
for those cases and pins refresh behaviour with tests.

Scope as restated by the owner on 2026-12-23 (escalation HEL-518-1798013660430-2b8114, answer
`proceed-with-restated-scope`) after premise validation found the original text partly stale:

- The "companion DataType" was retired by HEL-904: refresh writes the re-inferred schema onto the source row's own
  `inferred_schema` column (`SourceRefreshPreviewOps.refreshRest`, which a Sheets source uses as a `RestSource`).
- Ragged rows and trailing empty cells are already padded to `null` (HEL-504); the empty range is already zero rows on
  create. These get guard tests, not new code.
- The open defect: a blank cell INSIDE a row arrives as `""` and is kept, so a numeric column with one blank infers as a
  non-nullable string. Fix on the read side only, in `RestRowShape`, for `header_row` rows.
- The original "default to the first visible tab when the tab is omitted" line is DROPPED: the tab stays required
  (HEL-504 D8, "tab is required"). Nothing changes in `GoogleSheetsSourceConfig` or the Sheets request builder.
- Empty-range refresh: keep today's behaviour (the stored schema is replaced with an empty one) and pin it with a test.

## Acceptance criteria

- A sheet with ragged rows / trailing empty cells / blank interior cells infers a stable schema (blanks -> nullable,
  the column keeps the type of its non-blank cells), with no index-out-of-bounds; a blank interior cell reads as `null`,
  not `""`. Shown red first on today's code for the blank interior cell. Nullability is asserted where it is reported
  (the inference result and the create response's `inferredSchema`); a REST/Sheets source's stored schema records no
  nullability today (only CSV does, HEL-1424) and that is unchanged, so the stored/refreshed field is asserted by type.
- A mixed-type column infers the same promoted type the REST path infers for the same values, through the shared
  inference (asserted; no bespoke coercion in the connector).
- Refresh of a Sheets source re-reads and replaces the stored `inferred_schema` in place (still one source row, no
  duplicate); a failed read leaves the prior stored schema intact and answers a curated error.
- Tab selection and empty-range behaviour are covered by tests: an omitted or blank tab is refused naming `tab`; an
  empty range is zero rows with no error on create, and on refresh replaces the stored schema with an empty one.
- Backward-compatible with HEL-504-created sources (stored config unchanged; only the read result of `""` cells changes).
- The `googleSheets` feature flag (HEL-2216) gate is not weakened; tests turn it on, they do not bypass it.
- The header-row bounds (HEL-2203, HEL-2212, HEL-2215) still apply before any row is built; the change adds no
  allocation past them.

## Out of scope

- Incremental/append sync (HEL-428); Sheets refresh is a full re-read.
- UI/MCP.
- Any change to the request derivation or write paths (`GoogleSheetsSourceConfig`, config PATCH, inline roots,
  proposals): owned by HEL-2227.
- Defaulting an omitted tab.
