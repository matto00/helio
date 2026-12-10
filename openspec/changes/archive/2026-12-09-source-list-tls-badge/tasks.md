## Standing Constraints

## 1. Tests (red first)

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits 0
- [x] 1.2 Write `frontend/src/features/sources/ui/SourceListTable.tlsBadge.test.tsx` (insecure SQL row has the badge by accessible name = fixture warning; verify, no-tlsMode SQL and non-SQL rows have none); run it, verify it is RED, commit the red output as a `.txt` under the change dir

### Frontend

- [x] 2.1 Add `frontend/src/features/sources/ui/SqlTlsInsecureBadge.tsx` wrapping `WarningBadge` (text `⚠ TLS off`, label `SQL_TLS_WARNING`); verify typecheck passes
- [x] 2.2 Render it in `SourceListTable.tsx`'s name cell for `type === "sql" && config.tlsMode === "insecure"`; verify the new test turns GREEN

### Tests

- [x] 3.1 Mutation: drop/invert the predicate, verify the test goes red, restore; record the mutation runs as `.txt` evidence
- [x] 3.2 Run full `SourceListTable*.test.tsx`, `SqlTlsUi.test.tsx`, `SourcePagingWarning.test.tsx` and `SourcesPage*.test.tsx` files plus `npm run lint` and `npm run typecheck`; verify all pass
- [x] 3.3 Verify in the running app (own dev port, lane DB) an insecure SQL source shows the badge in light and dark themes at desktop and 390px widths, and a verify source shows none; save screenshots as evidence
