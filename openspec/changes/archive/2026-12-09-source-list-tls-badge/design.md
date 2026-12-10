## Context

See proposal.md - Why. `SourceListTable.tsx` (221 lines) already renders `PagingStoppedEarlyBadge` in the name cell
for a REST source with a `pagingWarning` (line ~160). That badge is a thin wrapper over `WarningBadge` in
`frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx`: one `span.truncated-row-count-badge`, `role="img"`,
`aria-label` + `title` = label, `--app-warning` colour, `--text-xs` semibold, `margin-left: var(--space-1)`.
The list's `DataSource` objects come from `GET /api/data-sources`; `SourceConfigPayloads.fromDomain` writes
`tlsMode` on every SQL config, and `SourceDetailPanel` already reads `source.config.tlsMode` from the same object.
The HEL-1864 warning sentence is `SQL_TLS_WARNING` in `frontend/src/features/sources/sqlTlsWarning.ts`, pinned to
`shared-test-fixtures/sql-tls/warning.json` by an existing test.

## Goals / Non-Goals

**Goals:** one badge, one predicate, reusing the existing badge treatment and warning sentence verbatim.

**Non-Goals:** no new CSS, no token changes, no edits to `SourceDetailPanel.tsx`, `SqlTlsWarning.tsx/.css`,
`TruncatedRowCountBadge.css` or any assistant TLS consent file (other running lanes own them).

## Decisions

1. **New `SqlTlsInsecureBadge` in `frontend/src/features/sources/ui/SqlTlsInsecureBadge.tsx`** wrapping
   `WarningBadge` with text `⚠ TLS off` and label `SQL_TLS_WARNING`. Alternative: add it to
   `TruncatedRowCountBadge.tsx` beside `PagingStoppedEarlyBadge` — rejected: that file is pipelines-owned and the TLS
   sentence is a sources concept; importing `WarningBadge` keeps the one visual treatment without moving ownership.
   The label reuses the seam-pinned sentence rather than a new string, so the list cannot drift from the detail panel.
2. **Predicate `source.type === "sql" && source.config.tlsMode === "insecure"`** inline in the name cell, after the
   paging badge branch. Absent `tlsMode` reads as verify (the backend's own default), so it shows no badge.
   Alternative: a shared `isInsecureSqlSource` helper — not worth it for one call site in this change; the detail
   panel's identical inline check is in a file this lane must not touch.
3. **No CSS file.** The badge inherits `.truncated-row-count-badge` (imported by `WarningBadge`'s module), already
   used in this same cell, so theme and phone behaviour match the paging badge by construction. The executor still
   verifies both themes at desktop and phone widths in the running app (the cell may wrap on phone; the badge is
   `white-space: nowrap`).
4. **Tests**: a new `SourceListTable.tlsBadge.test.tsx` (keeps `SourceListTable.test.tsx` from growing) rendering the
   table with an insecure SQL source, a verify SQL source, a SQL source with no `tlsMode`, and a REST/CSV source;
   asserts `getByRole("img", {name: SQL_TLS_WARNING})` appears exactly once, on the insecure row, and that the label
   string equals the fixture's `warning` (seam). Red first against unmodified `SourceListTable.tsx`; a mutation that
   drops the badge (or inverts the predicate) must turn it red.

## Risks / Trade-offs

- [Name cell crowding on phone with both paging and TLS badges] → Only REST sources get the paging badge and only SQL
  sources the TLS badge, so a row never carries both.
- [Non-owner viewers] → if the list ever returns a SQL source without `tlsMode`, it shows no badge (safe default;
  never a credential read).

## Planner Notes

- Self-approved: frontend-only scope, verified at Setup that the list payload carries `tlsMode` (no schema change).
- Self-approved: badge text `⚠ TLS off` (short, matches `⚠ Stopped early` / `⚠ Partial` family).
