## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD f2105c89a26154af92c4d89de02f9525d3426a88 (change dir untracked; the artifacts are planning-only).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/source-list-tls-badge/HEL-2012`.
Lane constraints read in full. I read no .env files, ran no pgrep/pkill and started no servers.

### What I verified (with evidence)

- **The list payload carries `config.tlsMode` for SQL sources (driver/design claim): TRUE.**
  `DataSourceRoutes.scala:145` maps list items through `DataSourceResponse.fromDomain`. The `SqlSource` case
  (`DataSourceResponses.scala:194-203`) emits `SqlSourceConfigPayload.fromDomain(s.config)`, and
  `SourceConfigPayloads.scala:108` always writes `tlsMode = Some(JsString(c.tlsMode.wire))`. Redaction keys
  (`SecretRedaction.scala` SecretKeys) do not include `tlsMode`. Frontend `fetchSources()`
  (`dataSourceService.ts:67`) reads `GET /api/data-sources` into `DataSource[]`, and `SqlSourceConfig.tlsMode?: SqlTlsMode`
  exists (`types/dataSource.ts:67`). The frontend-only scope is justified.
- **The detail panel uses the same predicate:** `SourceDetailPanel.tsx:257`
  `source.type === "sql" && source.config.tlsMode === "insecure"`. That is identical to design D2, so the
  narrowing typechecks.
- **The badge is reusable without new CSS (claim): TRUE.** `WarningBadge` is exported from
  `pipelines/ui/TruncatedRowCountBadge.tsx`. It renders `span.truncated-row-count-badge`, `role="img"`, and
  `aria-label`/`title`=label, and that module imports `TruncatedRowCountBadge.css`. The CSS uses `--app-warning`,
  `--text-xs`, `--weight-semibold`, `--space-1` and `white-space: nowrap`. `PagingStoppedEarlyBadge` is a thin
  wrapper over it, already imported by `SourceListTable.tsx:13` and rendered at :160-162. This matches the AC
  ("existing `PagingStoppedEarlyBadge` pattern and tokens").
- **The warning constant and seam:** `SQL_TLS_WARNING` is in `features/sources/sqlTlsWarning.ts`, and
  `shared-test-fixtures/sql-tls/warning.json` `.warning` is byte-identical. `SqlTlsUi.test.tsx:71` already pins
  them, so the spec's quoted sentence matches.
- **Phone width:** `/sources` renders only `SourceListTable` (`SourcesPage.tsx:216`). No alternate card list exists
  for phones, so one render site covers both widths.
- **Collision with existing tests:** `SqlTlsUi.test.tsx` asserts with `getByText/queryByText(SQL_TLS_WARNING)`.
  A `role="img"` span whose text is `⚠ TLS off` and whose sentence is only in `aria-label`/`title` cannot match ByText,
  so it cannot produce a duplicate match. Only `SourcePagingWarning.test.tsx` queries `"img"` among source tests, and it
  uses REST fixtures.
- **AC coverage:**
  - Badge on insecure + accessible name: D1, D2, tasks 2.1, 2.2.
  - Verify shows none: D2, test D4.
  - Jest for both cases: task 1.2, D4, including no-`tlsMode` and non-SQL cases.
  - Both themes: task 3.3.
  - Red-first and mutation: tasks 1.2 and 3.1.
  - No placeholders, TBDs or contradictions between proposal, design, tasks and spec.
- **Scope:** no API, schema or migration change is needed. The design names the files owned by other lanes and
  avoids them; `TruncatedRowCountBadge.css` is only imported, not edited.
- **Spec delta:** the ADDED requirement in `specs/sql-connection-tls/spec.md` does not contradict the base spec's
  "Only the owner controls the opt-out, and it is always visible" (`openspec/specs/sql-connection-tls/spec.md:95`).
  That requirement lists warning surfaces, but not as an exhaustive "only".

### Verdict: CONFIRM

### Non-blocking notes

- Task 3.2 should also run `SourcePagingWarning.test.tsx` and the `SourcesPage*.test.tsx` files. Both render
  `SourceListTable`, and the first queries `role="img"`.
- Base-spec hygiene: at archive, consider folding "the `/sources` list (badge)" into the surface enumeration of the
  existing "always visible" requirement, so the list of warning surfaces lives in one place. The ADDED requirement is
  acceptable as written.
- Task 3.3 needs an insecure SQL source in the lane DB, and only the lane DB (`helio_hel2012`). The executor should
  create it through the UI or API against local Postgres with the opt-out chosen, and delete it by exact id afterwards.
- The badge's `title` tooltip repeats the full sentence. That is consistent with the paging badge (server message as
  the label) and acceptable.
