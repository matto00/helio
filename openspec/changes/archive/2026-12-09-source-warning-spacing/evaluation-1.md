## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD e15ffe17dd7b0250b8c6211db86680b7b4535f54 (red-first 7313a1567, implementation e15ffe17d) against base
4ede941cc0dc015cb609387ec34e8c751fea5f2f, resolved live with resolve-review-base.sh.

### Phase 1: Spec Review — PASS
- AC1: both warnings measure 12 px (`--space-3`) below the Save/Cancel row, at 1280 and 390 px in both themes (my e2e
  run), and at 768 and 1440 px in the running app. Both warnings use the same rule
  (`SourceDetailPanel.css:254-257`, `.source-detail-panel > .edit-source-settings + …`).
- AC2: in the SQL settings form, toggle to TLS warning and TLS warning to the Row cap field both measure 16 px
  (`--space-4`), in both themes and at both widths.
- AC3: I checked the running app in both themes (see Phase 3).
- Add-source modal (third consumer): 8/8 px around the warning, which is the stated, deliberate change in design.md
  Decision 2. The other SQL-tab gaps are unchanged (host to port 0 px, which is pre-existing and out of scope).
- Tasks are all marked done, and 2.3 (shared warning surface) is explicitly not done, with the reason recorded, as
  Decision 3 allows.
- Scope: four product/test files, all frontend CSS plus one e2e spec. `SourceListTable.tsx` is untouched (0 diff hits).
  No backend, schema or API change.
- CONSTRAINTS C1–C15 are honored in the diff. The spec seeds the paging warning with `psql` through `db.cjs`, which
  uses the exported lane DB (C14).

### Phase 2: Code Review — PASS
Gates, my own fresh runs in WORKTREE_PATH after `npm ci` at the root and in frontend:
- `npm run lint`: exit 0, zero warnings
- `npm run format:check`: all files pass
- `npm run typecheck`: exit 0
- `npm test`: root 128/128 suites and 1309 tests; frontend 1109/1109 suites and 11449 tests; exit 0 (3 workers)
- `npm --prefix frontend run build`: exit 0
- e2e `e2e/hel2010-source-warning-spacing.spec.ts` (DEV_PORT=7442, lane DATABASE_URL, 2 workers): **4 passed**. This
  re-runs the spec as it stands after the executor's last edit (the switch to evidencePath), which the executor had
  not done.

Red verification (the executor's red-run.txt is a hand summary, so I reproduced it): I checked out the three CSS files
of 7313a1567 over HEAD, ran the HEAD spec, then restored them (`git status` clean, no diff afterwards). Result:
**4 failed**, with 8x "expected 12, measured 0", 4x "expected 16, measured 8", 4x "expected 16, measured 28",
4x "expected 28, measured 8" and 4x "expected 8, measured 20". The unchanged-gap measurements were identical before and
after (closed prev to warning 8 px, warning to next 12 px). This matches red-run.txt and the ticket's 0 / 8 vs 28 /
8 vs 20 figures exactly.

Code:
- DESIGN.md [mechanical] spacing: every new or changed value is a `--space-*` token. No raw px, no new colours.
- Removing `margin-bottom` from `.sql-tls-warning` causes no regression at the panel level. The panel-level warning's
  next sibling is always `.source-detail-panel__schema` or `.source-detail-panel__empty-schema`, both with
  `margin-top: var(--space-3)`, so warning to next block stays 12 px (measured with the form open and closed).
- The adjacent-sibling selector targets the `<section class="edit-source-settings">` itself, not the actions row. The
  pending-save `ConfirmInline` state is therefore covered: it measured 12 px below `.ui-confirm-inline` in the running
  app (light, 1440; evidence below).
- File sizes (under ~400): SourceDetailPanel.tsx 370 (unchanged), SourceDetailPanel.css 266, EditSourceSettings.css 125,
  SqlTlsWarning.css 15, spec 293.
- No dead code, no TODOs, no type escapes. Comments follow the existing ticket-tag convention.

### Phase 3: UI Review — PASS
Servers came from start-servers.sh on 7442/10349 with the lane DB, and assert-phase reported PASS. I used a throwaway
user, a REST source with a seeded paging warning, and an insecure SQL source. I deleted all of them afterwards, the
sources and connector through the API and the user by exact id.
- SQL source, desktop 1440, light, pending-save ConfirmInline: ConfirmInline to panel TLS warning 12 px, warning to the
  empty-schema block 12 px, form toggle to warning to Row cap 16/16 px. Evidence:
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval-desktop-light-sql-confirm.png
- SQL source, desktop 1440, dark, form open: the same visual rhythm, and the warning surface reads correctly in dark.
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval-desktop-dark-sql-open.png
- REST source, phone 390, dark, form open: actions to paging warning 12 px, warning to next 12 px, no horizontal
  overflow.
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval-phone-dark-rest-open.png
- REST source, 768, light: 12 px / 12 px, no overflow.
- Add-source modal SQL tab, 1100, light: 8/8 px around the warning.
  /home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/eval-1100-light-modal-sql.png
- Visual cohesion: the warnings now sit on the same 12 px panel rhythm as the schema and preview blocks. Inside the
  form, the warning is spaced like any other field.
- Console: no errors during the tested flows. The one logged error in the shared browser's history is a 403 on
  `/api/auth/login`, which these flows never call, so it does not come from this review.
- Evidence is self-authenticating (bounding-box deltas and the spec's `M|` lines). No claim rests on mtime ordering.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The spec does not exercise the pending-save ConfirmInline state, which I verified by hand. A short case (edit the
  query, Save, then assert the gap below `.ui-confirm-inline` is 12 px) would guard against a later change that keys
  the margin to the actions row.
- The committed red-run.txt and before-measurements.txt are summaries, not raw captures. My fresh red run confirms them,
  but future red artifacts should be the raw `M|` output.
- The committed `screenshots/after-*.png` come from a run before the spec switched to `evidencePath`. The spec now
  writes to the gitignored `e2e-evidence/`, so re-running it does not regenerate the committed set. That is acceptable
  as evidence; it just should not be presented as the spec's output.
