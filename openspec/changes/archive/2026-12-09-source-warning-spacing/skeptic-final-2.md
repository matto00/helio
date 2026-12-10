## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD 3f34a772fcd0d691f90e218435340a85bf2bb832. Live base from resolve-review-base.sh: 7c81adeb023e0e78b4cc14ff62dfa4a178570282 (origin/main, includes HEL-2030).

### What I verified (with evidence)

- **Spawn guard:** assert-cwd.sh READY (branch bug/source-detail-warning-spacing/HEL-2010).
- **Production diff** (`git diff 7c81adeb0...HEAD -- frontend`) is three hunks and nothing else:
  - `SqlTlsWarning.css`: drops `margin-bottom: var(--space-3)`.
  - `EditSourceSettings.css`: `.edit-source-settings__tls` gap goes from `--space-2` to `--space-4`.
  - `SourceDetailPanel.css:252-257`: `.source-detail-panel > .edit-source-settings + (.sql-tls-warning | .source-detail-panel__paging-warning) { margin-top: var(--space-3) }`.

  All values are tokens. `SourceListTable.tsx` is untouched. The fold-in commit changed only the spec and evidence.
- **Regression risk I checked:** removing the TLS warning's margin-bottom could have collapsed the gap below the closed-panel warning when the source has a real (non-empty) schema. It does not. `.source-detail-panel__schema`, `__preview` and `__empty-schema` each carry their own `margin-top: var(--space-3)` (SourceDetailPanel.css:153-157 and :216-217), so the warning-to-next gap stays 12 px for both the empty-schema and the populated-schema successors. There are three `SqlTlsWarning` consumers (SourceDetailPanel.tsx:257, EditSourceSettingsSql.tsx:71, forms/SqlTab.tsx:195), and all three are measured.
- **Spec re-run by me** (start-servers.sh with the lane DATABASE_URL; assert-phase PASS; `nice -n 19 npx playwright test e2e/hel2010-source-warning-spacing.spec.ts --workers=2 --reporter=list`, unfiltered): **6 passed**. These `M|` values hold at desktop 1280 and phone 390, in light and in dark:
  - actions→paging 12, actions→panel TLS 12 (AC1; the two warnings are identical).
  - warning→next 12, open and closed; closed prev→warning 8, unchanged from before.
  - In the SQL form: toggle→TLS 16 and TLS→Row cap 16 (AC2, even).
  - In the modal: toggle→TLS 8 and TLS→role hint 8; the other field pairs are unchanged at 0.
  - **confirm row→warning 12** for REST and SQL (fold-in AC).
- **Theme switching is real:** the spec's `helio-theme` key equals `ThemeStorageKey` (frontend/src/theme/theme.ts:3). My live session reported `documentElement.dataset.theme` as `dark` or `light` after each switch.
- **Fold-in red, reproduced independently without touching code.** In the live app (390 px, dark, SQL source, confirm row raised), I injected a page-only `<style>` that set the adjacency rule's `margin-top` to 0. Confirm row→warning read 12, then **0** with the override, then 12 again after I removed it. The case is a real red/green guard on the shipped rule. This matches red-run-confirm-row.txt's values and the evaluator's file-revert reproduction.
- **Nothing saved:** after Edit → Save settings → confirm row → Back to editing → Cancel, `GET /api/data-sources` still returned `query: SELECT 1` and `endpoint: /v1/items`.
- **Visual judgment against DESIGN.md on the post-HEL-2030 flat panels** (my own screenshots, read and inspected):
  - desktop dark REST open form: /home/matt/Development/helio/.concertino/scratch/HEL-2010/skf2-desktop-dark-rest-open.png
  - desktop light SQL open form: /home/matt/Development/helio/.concertino/scratch/HEL-2010/skf2-desktop-light-sql-form.png
  - phone dark SQL confirm row, scrolled clear of the bottom nav: /home/matt/Development/helio/.concertino/scratch/HEL-2010/skf2-phone-dark-sql-confirm.png
  - phone dark modal SQL tab: /home/matt/Development/helio/.concertino/scratch/HEL-2010/skf2-phone-dark-modal-sql.png

  The warning now sits on the same 12 px rhythm as the empty-schema and preview blocks below it. In the form, the TLS group reads as an ordinary 16 px field row. The two warnings are visually identical, use the same surface tokens in both themes, and add no new one-off component. At 390 px there is no horizontal overflow (`scrollWidth <= innerWidth`) and no console errors. The modal's 8/8 matches that tab's tight field rhythm.

  The screenshots are corroboration only. The load-bearing evidence is the bounding-box `M|` values above, which are self-authenticating, and the in-browser mutation. None of the evidence depends on mtimes.
- **Cleanup:** I deleted my throwaway sources and connector through the API (204 each) and the user by exact id (2b54d0d8-2dd1-4647-9366-e55bf0619050) with the lane DB. Servers are stopped with stop-servers.sh (STOPPED 7442,10349).

### Judgment on the known evidence weaknesses

- **red-run-confirm-row.txt** says "nothing else removed" in its header, but its footer discloses that the repeated error blocks were collapsed. That is a wording inconsistency, not a fabrication. The `M|` lines and the pass/fail summary are consistent with what I and the evaluator reproduced. The file is honest enough, and its claim is independently corroborated.
- **Committed phone confirm screenshots** (for example `screenshots/post-merge-phone-dark-sql-confirm.png`, which I viewed): the fixed bottom nav covers the warning, so the image does not show the gap it is named for. It is weak evidence, but the AC is carried by the spec measurements. My scrolled capture above shows the gap correctly.
- **Evaluator runs piped through grep:** they do not affect this verdict. I re-ran the whole spec unfiltered.

### Verdict: CONFIRM

Every AC traces to code and to a measured, reproduced value:

- AC1: SourceDetailPanel.css:252-257; 12/12 px.
- AC2: EditSourceSettings.css TLS gap plus SqlTlsWarning.css margin removal; 16/16 px.
- AC3: both themes and both widths, checked live against DESIGN.md.
- Fold-in: spec:241-292; 12 px, red without the rule.

### Non-blocking notes

- At delivery, consider fixing the header of red-run-confirm-row.txt (say the error blocks were condensed). Also consider replacing or dropping the phone confirm screenshots in which the nav hides the warning: scroll first, or capture the panel element.
- The shared `ConfirmInline` wraps "Save and re-read" / "Back to editing" to three lines at 390 px. This is pre-existing and shared-component scope, so it is a follow-up candidate, not part of this PR.
- The add-source modal SQL tab's 0 px field stacking is pre-existing and already flagged in design.md Planner Notes for follow-up triage.
