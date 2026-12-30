## Standing Constraints

- [C1] Public text (commits, tests, comments, reports, this folder) uses only the neutral words of the two ticket titles in `ticket.md`; details go to the run's private evidence folder.
- [C2] Red first, then the fix; raw red and green output goes to the private evidence folder, not into the repository.
- [C3] Never read or print an env file or `.claude/settings.local.json`; never dump the environment; exact PIDs only; no production.
- [C4] At most 2 test workers, `nice -n 19`, `HELIO_TEST_JVM_XMX=2g`, `sbt -J-Xmx6g`; one full backend suite at a time through the lock file.
- [C5] No new or grown file past about 400 lines.

## 1. SQL sources

- [x] 1.1 Add the new accepted and refused spellings to the existing tables of the guard specs (postgresql, mysql, bigquery, an unknown dialect), among the others
- [x] 1.2 Decide the `AS` label rule from the token position in `ReadOnlySqlGuard`
- [x] 1.3 Repeat the comparison with real PostgreSQL and MariaDB servers over the changed guard (private evidence)

## 2. Dashboard imports and layouts

- [x] 2.1 Route spec: import, layout write and layout repair over and at the id limit; round trip of a normal export
- [x] 2.2 Id limit for imports, in one collection, before any other id check
- [x] 2.3 Id limit in `validateDashboardLayoutPayload` (trimmed ids, all breakpoints together, with a test for padded ids) and in the output-control id check
- [x] 2.4 `DistinctNames` for the id comparisons in the import, the layout repair and the output-control check
- [x] 2.5 `LayoutPolicy.sameItems` over sorted items
- [x] 2.6 `LayoutValidator` in one ordered pass, compared with the pairwise version over generated layouts; message at the cap
- [x] 2.7 `DashboardLayoutRepair`: lookups by panel id, the bounded message; `LayoutValidator.describe` shortens a long id
- [x] 2.8 Measure the largest import on the real route again (private evidence)

## 3. Checks

- [ ] 3.1 Mutations of each new rule turn a test red (private evidence)
- [ ] 3.2 Scala quality check, then the full backend suite once on the final code
