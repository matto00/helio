# HEL-2012: Source list: badge for SQL sources with TLS verification off

## Description

Since HEL-1864, a SQL source with `tlsMode: "insecure"` shows a warning on its detail panel, in its settings form and
on the create form. The source list shows nothing for it. That matters because every SQL source that existed before
HEL-1864 was grandfathered as insecure, so an owner cannot see from the list which sources still have verification off.

## Acceptance criteria

- [ ] The source list shows a badge on every SQL source whose `tlsMode` is `insecure`, using the existing
  `PagingStoppedEarlyBadge` pattern and tokens. The badge has an accessible name.
- [ ] A `verify` source shows no badge.
- [ ] Jest tests cover both cases.
- [ ] Checked in both themes.

origin_kind: followup
origin_ticket: HEL-1864

## Agent notes

- `SourceListTable.tsx` (around lines 160-161) shows the existing paging badge.
- The warning text constant and the seam fixture live under `shared-test-fixtures/sql-tls/`.

## Driver brief (claims to verify, not facts)

- Frontend only unless `GET /api/data-sources` lacks `tlsMode` for SQL sources (verified at Setup: it carries it —
  `SourceConfigPayloads` writes `tlsMode` on every SQL config read; the detail panel already reads
  `source.config.tlsMode` from the same list-sourced object). Never expose any credential field.
- Avoid files running lanes edit: `SourceDetailPanel.tsx`, `SqlTlsWarning.css`, the paging warning CSS (HEL-2010);
  `AssistantTlsConsent` (HEL-2016).
- Both themes, desktop and phone widths, checked in the RUNNING app.
- Red first: jest proving an insecure SQL source shows the badge with its accessible name and verify / non-SQL sources
  show none; a mutation hiding the badge turns it red.
