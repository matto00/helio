## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD d36cdd5df9a8c8f9bba29ce98b35743320a35cee against the live review base f2105c89a (resolve-review-base.sh, exit 0).

### What I verified (with evidence)

- Spawn cwd: assert-cwd.sh READY (branch bug/source-detail-warning-spacing/HEL-2010).
- Diff: three CSS hunks only, plus one e2e spec and change-dir artifacts. SourceListTable.tsx, backend and schemas are not touched.
  - SqlTlsWarning.css: `margin-bottom: var(--space-3)` removed.
  - EditSourceSettings.css: `.edit-source-settings__tls` gap from `--space-2` to `--space-4`.
  - SourceDetailPanel.css:254-257: `.source-detail-panel > .edit-source-settings + .sql-tls-warning` and the same for
    `+ .source-detail-panel__paging-warning` get `margin-top: var(--space-3)`.
- No panel regression from removing the TLS warning's margin. The next sibling in the panel is always
  `.source-detail-panel__schema` (SourceDetailPanel.css:153-157, `margin-top: --space-3`) or `__empty-schema` (:216-217,
  `margin-top: --space-3`), so the 12 px below the warning now comes from the following block. With the form closed,
  the header's `margin-bottom: --space-2` still gives 8 px above the warning, which is unchanged. The selector keys on
  the form `<section>`, not the actions row, so ConfirmInline replacing the actions row is covered.
- I ran the spec myself (lane DB exported, DEV_PORT 7442, 2 workers, nice 19): **4 passed**. The fresh `M|` lines were
  identical at desktop 1280 and phone 390, in light and in dark:
  rest open actions->paging 12; sql open actions->panel tls 12 (AC1, both warnings equal); open warning->next 12;
  closed prev->warning 8 and closed warning->next 12 (unchanged); sql form toggle->tls 16 and tls->row cap field 16
  (AC2); modal toggle->tls 8 and tls->role hint 8; modal host->port 0 and hint->query 0 (pre-existing, unchanged).
- Red: the committed red-run.txt and before-measurements.txt are hand summaries, and they say so ("Output filtered").
  evaluation-1.md records an independent red reproduction (the three CSS files of 7313a1567 over HEAD, 4 failed,
  0/8/28/20 values). Those values match the ticket's own figures (0 px, about 8 vs 28, 8 vs 20). The mutations in
  mutations.txt each map to a distinct assertion. I did not re-run the red myself: the evaluator's reproduction is
  pasted and specific, and the before values are corroborated by the ticket text from HEL-1864, so I count it as
  sufficient.
- Committed screenshots: these predate the evidencePath switch. I compared committed
  `screenshots/after-desktop-light-sql-open.png` with my fresh run's `desktop-dark-sql-open.png`, and the layout is
  identical. The CSS has not changed since they were taken (diff above), so they are honest after-state evidence.
  They are not the spec's output, and after-measurements.txt does not claim they are.
- Visual judgment against DESIGN.md, from fresh screenshots of my own spec run, persisted:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/desktop-dark-sql-open.png`:
    the panel TLS warning sits on the same 12 px rhythm as the empty-schema block below it. It no longer butts
    against Save/Cancel. The surface wash reads correctly in dark.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/phone-light-sql-open.png`:
    at 390 px in light, the form's toggle, warning and Row cap are evenly spaced, with no overflow.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/desktop-light-modal-sql.png`
    (and the committed `after-desktop-dark-modal-sql.png` for dark): the modal shows 8/8 around the warning, in the
    same rhythm as that field's label-to-control `--space-2`.
  - `/home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/e2e-evidence/HEL-2010/desktop-dark-rest-open.png`,
    plus the evaluator's `eval-phone-dark-rest-open.png`: the paging warning sits 12 px below the actions row, and the
    REST and SQL warnings match each other.
  - Modal 8 px next to settings form 16 px, side by side: each value matches the stack it lives in. The modal SQL tab
    uses `--space-2` between label and control, and its fields sit 0 px apart (pre-existing). The settings form is a
    `--space-4` column. Making both 16 would make the modal warning the one loose element in a dense stack, and making
    both 8 would bring back the AC2 unevenness in the form. I judge the divergence correct.
  - Tokens only. The warning surface, colours and copy are unchanged. Light/dark parity holds.
- Prettier is clean on the changed files and eslint on the spec exits 0. The evaluator's full gate run (lint,
  typecheck, root and frontend jest, build) is pasted in evaluation-1.md, and these CSS-only hunks cannot affect jest.
- Residue: 0 `hel2010-%` data sources in helio_hel2010 after my run. The spec deletes its sources and connector by id.
- Servers were started with start-servers.sh (assert-phase PASS) and stopped with stop-servers.sh (STOPPED 7442,10349).

### Verdict: CONFIRM

### Non-blocking notes

- In the settings form, the warning is now 16 px from its toggle and 16 px from Row cap. That reads as its own row,
  not as attached to the toggle. This is exactly what AC2 asks for ("even"), and it matches every other field gap in
  the form, so I am not refuting it. A future design pass could weigh proximity grouping (for example the toggle and
  the warning as one field with an 8 px inner gap and a 16 px outer gap). That would need an AC change.
- The spec does not cover the pending-save ConfirmInline state. The evaluator verified it by hand, and the selector is
  keyed on the form, so the risk is low. A one-line case would still guard it.
- Future red artifacts should commit the raw `M|` output rather than a summary.
- The modal SQL tab's 0 px field stacking is pre-existing and stays out of scope. It belongs in the Delivery follow-up
  triage, as design.md says.
- Gate-defect check: no report in the chain discloses unsound mtimes, and nothing here rests on mtime ordering.
