## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: c106b30ad04b963bf182fe710179a3678a2ac069 (implementation c1216ce6a + clean merge of origin/main 7c81adeb0).
Diff base (live-resolved via resolve-review-base.sh): 7c81adeb023e0e78b4cc14ff62dfa4a178570282.
Code diff: `SourceListTable.tsx` (+4), new `SqlTlsInsecureBadge.tsx` (7 lines), new `SourceListTable.tlsBadge.test.tsx` (102 lines),
plus change-dir artifacts.

### Phase 1: Spec Review — PASS
- AC1 (badge on every insecure SQL source, `PagingStoppedEarlyBadge` pattern and tokens, accessible name): met. The badge is
  `WarningBadge`, the component `PagingStoppedEarlyBadge` wraps, so it gets the same `.truncated-row-count-badge` class, colour token,
  type scale and `role="img"` + `aria-label`/`title`. Its label is `SQL_TLS_WARNING`, which is byte-equal to
  `shared-test-fixtures/sql-tls/warning.json`'s `warning`. The test asserts the label against the fixture file and the running app
  confirmed the same.
- AC2 (a `verify` source shows no badge): met for `verify`, for a SQL source with no `tlsMode`, and for dataset, CSV and REST
  sources (jest, and the running app for the `verify` and REST cases).
- AC3 (jest covers both cases): met, 8 tests.
- AC4 (both themes): checked by me in the running app (Phase 3).
- No AC was reinterpreted. All tasks are checked and match the diff. There is no scope creep and no API or schema change:
  `GET /api/data-sources` already carries `config.tlsMode`, and I confirmed this live. The spec delta matches what was built. `CONSTRAINTS` is empty.
- C12 (red first): the pre-commit hook refused a separate red commit, so `red-run.txt` was committed with the implementation as
  evidence. The lane's C12 fallback allows this. I verified it independently (mutations below).

### Phase 2: Code Review — PASS
Gates, my own fresh run in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: clean (0 warnings)
- `npm run format:check`: all files pass
- `npm run typecheck`: clean
- `npm test`: root 128/128 suites (1309 tests), frontend 1128/1128 suites (11625 tests), all passing
- `npm --prefix frontend run build`: succeeded

Mutations, my own runs in a throwaway detached worktree at c106b30ad (removed afterwards). Each was a full run of the spec file:
- Unmutated baseline: 8/8 pass
- M1, badge never rendered (predicate → `false`): RED, 2 failed
- M2, predicate `tlsMode !== "verify"` (badge also shown on the absent-tlsMode row): RED, 3 failed
- M3, label changed from `SQL_TLS_WARNING` to `"TLS off"`: RED, 2 failed
- M4, `source.type === "sql"` guard removed: the suite fails to compile (ts-jest type error, 0 tests run). The type union
  enforces the guard, so this mutation cannot ship either.

Standards:
- CONTRIBUTING: imports are module-level with no inline FQNs. The comment uses a ticket prefix, which line 38 sanctions. There
  is no dead code. File sizes are 225, 7 and 102 lines, all well under the ~400-line budget.
- DESIGN [mechanical]: no CSS, inline style or literal was added. The badge reuses the existing shared badge treatment and tokens.
- Type safety: the test uses `as DataSource` / `as unknown as DataSource` casts on its fixtures only, which is acceptable in a test.
- Security: the list reads only `tlsMode`. No credential field renders: the test asserts the row has no `reader`/`***`, and in the
  running app `main` had no user, password or `***` text.
- DRY / no over-engineering: a single 7-line wrapper and one inline predicate, which matches design D1/D2.

### Phase 3: UI Review — PASS
Servers came up via start-servers.sh on 7444/10351 with the lane DB helio_hel2012, and assert-phase `servers` passed. The shared
browser had no open dialog and every result came from a page on port 7444. Seed data was a throwaway user with an insecure SQL
source, a verify SQL source, and a REST source with a stored `paging_warning` so the two badges could be compared side by side.
- Happy path: exactly one `⚠ TLS off` badge, on the insecure row, with an accessible name equal to the fixture sentence. The verify
  row shows none.
- Cohesion with `⚠ Stopped early` on the new flat canvas: both badges share the same class, colour (dark rgb(245,185,68) / light
  rgb(133,85,26)), 12px size, weight 600, 4px left margin and nowrap. At desktop both sit inline after the name. At 390px both wrap
  under the name at the same x offset.
- Both themes at 1440 and 390: no horizontal document overflow and the badge stays fully visible. The cramped Kind/Used by/Updated
  header at 390px is the same for every row and comes from the table, not from this change. 1100 and 768 were not measured
  separately. The badge is inline content in the name cell with the same class as the existing paging badge, so those widths are
  covered by construction.
- Console: the only error was the pre-login `401 /api/auth/me`. Nothing came from the sources flow.
- Residue: the user was deleted by exact id via `buildUserDeleteSql`, leaving 0 data_sources and only the system user. The servers
  were stopped via stop-servers.sh and the browser was left on about:blank with the theme restored to dark.

Screenshots (persisted):
- /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino/scratch/HEL-2012/eval1-dark-desktop.png
- /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino/scratch/HEL-2012/eval1-dark-phone.png
- /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino/scratch/HEL-2012/eval1-light-desktop.png
- /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino/scratch/HEL-2012/eval1-light-phone.png

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `files-modified.md` lists `evidence/*.png` as a change artifact, but `*.png` is gitignored (`.gitignore:48`), so the executor's
  screenshots exist only in the worktree and are not committed. Either drop that line or persist them via persist-evidence.sh.
- `red-run.txt` is self-described as abbreviated. The mutation runs above are the stronger red evidence.
