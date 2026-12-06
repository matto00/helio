## Standing Constraints

- [C1] Never read, print or source any .env file (scripts/concertino/.concertino.env included); no env-dumping commands.
- [C2] Lane DB `helio_hel1991` only (JDBC form with ?user=$USER or DB_USER); never migrate/repair/write shared `helio`.
- [C3] Content of the renamed migration is byte-identical (git mv); the zero-content diff is shown as evidence.
- [C4] sbt starts with exactly `nice -n 19 sbt -J-Xmx3g`; no shell redirects; shards finish under 600 s.
- [C5] Red evidence committed as .txt before the rename; scratch only in main checkout .concertino/scratch/HEL-1991/.

## 1. Backend

- [x] 1.1 Re-check `git ls-tree origin/main backend/src/main/resources/db/migration/`; confirm V154 is still free
- [x] 1.2 Red: on the unchanged tree (a) FlywayNonSuperuserMigrationSpec fails with "Found more than one migration
  with version 153" and (b) a fresh lane DB boot via start-servers.sh (lane DATABASE_URL exported in the same command)
  logs the same error; save both as .txt evidence (state the method) and commit before the rename
- [x] 1.2a Read-only: `SELECT version, description FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 5`
  on the shared `helio` DB (no writes); record whether any V153 row exists
- [x] 1.3 `git mv` V153__cap_api_token_expiry.sql to V154__cap_api_token_expiry.sql; verify 100% rename, same blob SHA
- [x] 1.4 Update CLAUDE.md `/api/tokens` line (migration V153 -> V154); re-grep V153/cap_api_token_expiry outside
  openspec/changes/archive shows only the OAuth references

## 2. Tests

- [x] 2.1 Green: FlywayNonSuperuserMigrationSpec passes; drop/recreate lane DB, boot via start-servers.sh migrates
  through V153 (oauth) and V154 (token cap); flyway_schema_history rows saved; servers stopped with stop-servers.sh
- [x] 2.2 RLS probe as NOSUPERUSER NOBYPASSRLS owner (throwaway schema copy, as HEL-1858 did): V154 bytes cap
  NULL/+400d rows, leave +30d, relforcerowsecurity = t after; mutation without NO FORCE bracket is red; saved as .txt
- [x] 2.3 Full backend `testFull` in shards (EmbeddedPostgres per spec, not the lane DB), every shard green; saved
