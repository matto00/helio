## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD 0342e4fc729b9a5206e3670aa86f94ad81cb8887 (after the squash 535c5f6b2, the archive 059e44162 and the merge of origin/main 9d832e1b7).

### What I verified (with evidence)
- **Spawn guard:** `assert-cwd.sh` printed READY (branch bug/audit-table-stable-widths/HEL-2075). The worktree was clean.
- **Review base, resolved live:** `resolve-review-base.sh` gave 9d832e1b78c4 (origin/main, HEL-2087), which is the HEAD's merge parent.
  - `git diff BASE...HEAD` lists 25 files. Each one is a ticket file (AuditEventTable.tsx/.css/.test.tsx, the e2e guard, the DESIGN.md note, the synced `openspec/specs/audit-events-ui/spec.md`) or an artifact of the archived change dir.
  - No stray files. The `.concertino`-ignored `workflow-state.md` is excluded via `.git/info/exclude` and is not in the diff.
  - Nothing from HEL-2081 or HEL-2087 shows in the triple-dot diff, so the merges brought in no unreviewed lane code.
- **Synced spec:** The added requirement in `openspec/specs/audit-events-ui/spec.md` is byte-identical to the archived delta's ADDED requirement. I checked this with `diff`; the only difference is the `## ADDED Requirements` header.
- **AC1, widths stable across every sort and direction:**
  - CSS: `table-layout: fixed`, `th--*` percentages summing to 100 (17/32/14/10/27), and `width: max(100%, 54rem)`.
  - There is no JS measurement.
  - Fresh e2e run at this head, light and dark, 1280 px: all 11 sort states gave `[147.89, 278.39, 121.80, 87, 234.92]`.
  - The archived red run on the old CSS showed 23 width moves.
- **AC2, long id at 390 px:**
  - The 110-character id has 1 line top.
  - The id element is clipped before focus (sw 660 > cw 252) and the scroll box scrolls (864 > 340).
  - Tab reaches the id. When focused it is shown in full (252 <= 252) and `title` holds the full id. The text content is the full id, which covers screen readers.
  - No When cell spills under sans, serif or mono. UUID slack is 36 px.
- **AC3, both themes against DESIGN.md:** I viewed the running-app screenshots captured by the guard at this head:
  - `.../evidence/e2e-evidence/HEL-2075/widths-light-1280.png`
  - `.../widths-dark-1280.png`
  - `.../id-dark-390-unfocused.png`
  - `.../id-light-390-focused.png`
  - All under `/home/matt/Development/helio/.concertino/runs/HEL-2075/`.
  - Findings:
    - The mono micro muted id line ellipsises cleanly.
    - The focus ring uses `--app-focus-ring` and is visible in light.
    - The header eyebrow and row rhythm are unchanged.
    - Dark parity holds.
    - Tokens only, apart from `margin-top: 2px`, which was pre-existing.
  - DESIGN.md got a concise pattern note.
- **Standing Constraint C1 (never delete audit rows):**
  - The guard spec only INSERTs. A grep for delete/truncate/update matches only comments.
  - The registry teardown deletes users, not audit rows, and it reported "deleted 6/2 recorded throwaway user(s)" without error.
  - I wrote no SQL.
- **Gates re-run by me at this head:**
  - `npm ci`.
  - Jest `features/audit`: 5 suites, 39 tests passed.
  - `npm run lint` (0 warnings) and `npm run typecheck`: clean.
  - Prettier check on every changed source/doc file: clean.
  - Playwright on lane DB helio_hel2075, ports 7507/10414, 2 workers: `hel2075-audit-table-stable-widths.spec.ts` plus `hel2047-audit-server-sort.spec.ts` gave 6 passed (light). The guard with HEL2075_THEME=dark gave 2 passed.
  - These ran under the merged playwright.config.ts (HEL-2087 touched it).
- **File length:** the touched source files are 101, 134 and 126 lines, and the spec is 255. All are under ~400.
- **Red evidence:** archived `evidence/red-run-old-css.txt` and `final-green-and-mutation-runs.txt` show:
  - The guard fails on the old CSS.
  - It fails under both mutations: `table-layout: auto`, and `white-space: normal` on the id.
- **Cleanup:**
  - Servers stopped with `stop-servers.sh` (STOPPED 7507,10414).
  - I did not use the shared MCP browser.
  - Nothing committed.

### Verdict: CONFIRM

### Non-blocking notes
- Fixed percentages tuned to fit mono leave about 60 px unused in When under sans at desktop. Action labels therefore wrap to 2–3 lines. Height changes only; accepted in round 2.
- The new e2e spec has no shard-weight row yet. That is expected until the next regeneration.
- At this head, the PR's CodeQL checks were still pending. The other CI checks were not yet listed when I looked.
