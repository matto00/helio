## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: c106b30ad04b963bf182fe710179a3678a2ac069. Live-resolved base (resolve-review-base.sh, exit 0):
7c81adeb023e0e78b4cc14ff62dfa4a178570282. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/source-list-tls-badge/HEL-2012`.

### What I verified (with evidence)

- **Diff (ground truth).** Code is +4 lines in `SourceListTable.tsx` (an inline predicate
  `source.type === "sql" && source.config.tlsMode === "insecure"` rendering `<SqlTlsInsecureBadge />` after the paging
  badge in the name cell), a new 7-line `SqlTlsInsecureBadge.tsx` (`<WarningBadge text="⚠ TLS off" label={SQL_TLS_WARNING} />`),
  and a new 102-line jest file. There are no CSS, backend or schema changes, and no files owned by other lanes are touched.
- **AC1 (badge on every insecure SQL source, paging-badge pattern and tokens, accessible name).** The badge reuses `WarningBadge`,
  the same component `PagingStoppedEarlyBadge` wraps (`span.truncated-row-count-badge`, `role="img"`, `aria-label` and `title`).
  `SQL_TLS_WARNING` is byte-equal to `shared-test-fixtures/sql-tls/warning.json` `warning` (I read both). In the RUNNING app
  (lane DB helio_hel2012, ports 7444/10351) two `role=img` elements had the fixture sentence as `aria-label`: one on the short-named
  and one on the long-named insecure SQL source.
- **AC2 (verify shows none) and the spec delta's absent and non-SQL cases.** In the running app the "Orders DB verify" row has
  no badge. Jest covers verify, absent `tlsMode`, dataset, csv and rest. The backend list payload always writes `tlsMode`
  (`SourceConfigPayloads.scala:108`), and live `GET /api/data-sources` returned `"tlsMode":"insecure"`/`"verify"` per SQL row.
- **AC3 (jest).** My fresh run: `npx jest --testPathPatterns='SourceListTable|sqlTls|SqlTls' --maxWorkers=3` reported 4 suites and
  27 tests passed. eslint `--max-warnings=0` exit 0, prettier --check clean, and `npm run typecheck` clean on the changed files.
- **Mutation strength (my own runs).** I ran these in a detached scratch worktree at c106b30ad, using full spec-file runs, and
  removed the worktree afterwards:
  - M-a: badge hidden (`&& source.id === ""`) gave 2 failed / 8.
  - M-b: predicate weakened to truthy `tlsMode` gave 3 failed / 8.
  - M-c: `tlsMode` check dropped, so every SQL row is badged, gave 4 failed / 8.

  All three mutations are caught.
- **Red-first.** `red-run.txt` claims the 2 positive tests failed against unmodified `SourceListTable.tsx` and the negatives passed
  vacuously. My M-a (the badge never renders, which is equivalent to the pre-change table) reproduces exactly 2 failed / 6 passed.
  That independently corroborates the red claim. The pre-commit hook refused a separate red commit, and the lane's C12 fallback
  covers committing the red run as `.txt` evidence. I accept that, given the reproduced red.
- **No credential exposure.** In the running app the `main` text had no `reader`, `pw` or `***`. The jest credential assertion
  passes. The component reads only `config.tlsMode`.
- **File sizes.** 225, 7 and 102 lines, all well under 400.
- **UI / design judgment in the running app, both themes, 1440 and 390.** I checked the shared browser first: no dialog was
  open, it was on about:blank, and every result came from port 7444. I seeded one REST source with a stored paging warning beside
  the TLS badges for a side-by-side comparison. The computed styles of `⚠ TLS off` and `⚠ Stopped early` are identical: dark
  rgb(245,185,68) and light rgb(133,85,26), 12px, weight 600, margin-left 4px. At desktop both badges sit inline after the name.
  On the long name the TLS badge wraps with the last word, which reads well. At 390px both badges drop under the name at the same
  x offset (36). The TLS badge stays inside its cell (right 91 < cell right 113), and there is no document overflow (scrollWidth −
  innerWidth = 0). The text is short and uses the same glyph-plus-word grammar as the "⚠ Stopped early" / "⚠ Partial" family.
  Light and dark are at parity on the flat canvas. Console: only the pre-login 401 on `/api/auth/me`.
  Screenshots (persisted):
  - /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino-skeptic-skeptic-dark-desktop.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino-skeptic-skeptic-light-desktop.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino-skeptic-skeptic-light-phone.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2012/evidence/.concertino-skeptic-skeptic-dark-phone.png
- **Cleanup.** The seeded user 73cfd455-b9e4-4665-aab3-238eed3a3d4d was deleted by exact id via `buildUserDeleteSql` plus psql on
  helio_hel2012. Afterwards users, data_sources and connectors counts were all 0. Servers were stopped via stop-servers.sh
  (`STOPPED ports=7444,10351`). The browser was left on about:blank with the theme restored to dark.
- **No mtime-ordering evidence** is relied on anywhere in this report.

### Verdict: CONFIRM

### Non-blocking notes
- At 390px the pre-existing `⚠ Stopped early` badge overflows its name cell's right edge (right 131 vs cell 113). It still
  renders without document overflow. This predates the change and the TLS badge does not have the problem. It is a possible
  polish follow-up for the paging badge's owner, not this PR.
- `evaluation-1.md` is untracked in the worktree. The orchestrator should commit it with the delivery artifacts.
- The evaluator's non-blocking note stands: `files-modified.md` lists gitignored `evidence/*.png`.
