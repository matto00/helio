## Why

HEL-1013 made REST sources able to follow pagination, but the web client's add-source form cannot set it, so a
web user's paged REST source silently reads one page. Only the API and MCP can configure paging today.

## What Changes

- The add-source REST form (`RestApiForm`, inside `AddSourceModal`) gains an optional "Pagination" section: a style
  choice (none, link, next_url, cursor, page, offset), each style's own fields, and max requests.
- The user can set, change and clear the configuration before create. Clearing returns to "none".
- The shared REST-config composer (`useRestSourceForm.buildRestSourceConfig`) emits `pagination` only when a style is
  chosen, holding only that style's keys and only the optional keys the user filled. No style chosen means no
  `pagination` key at all, never a default block. Infer, test and create all send the same shape.
- Client validation mirrors `RestPagination.parse` (required fields, trimmed non-empty strings, whole-number bounds,
  per-style key set). Bounds come from one client module that a guard test pins to the JSON schema and the
  backend constants through a shared fixture.
- A seam test: a shared fixture of form states, their expected wire `pagination` objects and the backend's verdict,
  consumed by a jest test (client) and a Scala spec (`RestPagination.parse`/`toJson`), so client and server cannot
  disagree silently.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `rest-source-pagination`: adds a requirement that the web add-source form can configure, change and clear paging,
  validates it the way the backend does, and sends no `pagination` key when none is chosen.

## Impact

- Frontend: `frontend/src/features/sources/hooks/useRestSourceForm.ts`, `ui/forms/RestApiForm.tsx` (plus a new
  pagination sub-form component and its CSS), `services/dataSourceService.ts` (`RestApiConfigBody.pagination`).
- Tests: jest for the form, hook and guard; a test-only Scala seam spec; a new `shared-test-fixtures` file; e2e.
- No backend behaviour change, no API change, no migration (latest stays V149), no helio-mcp change.

## Non-goals

- Editing an existing source's config, pagination included (HEL-1907; the API has no such route).
- Rendering the backend's `pagingNotice` in the client.
- Any change to how pages are followed, or to the sibling lanes' files (HEL-1898 `DataSourceService`, HEL-1163
  `helio-mcp/src/httpClient.ts`).
