## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4ede941cc0dc015cb609387ec34e8c751fea5f2f (change dir untracked; no code changes yet).

### What I verified (with evidence)

- spawn-cwd guard: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/source-detail-warning-spacing/HEL-2010`.
- Read ticket.md, proposal.md, design.md, tasks.md, workflow-state.md. No TODO/TBD placeholders. `skip_specs: true` is
  justified: the change is CSS only, with no API or schema change.
- design.md Context claims, checked against the live files:
  - `SourceDetailPanel.tsx:248-270`: `EditSourceSettings` (when open), then `<SqlTlsWarning />` (line 257), then
    `.source-detail-panel__paging-warning` (line 261). Confirmed.
  - `SourceDetailPanel.css:1-7`: `.source-detail-panel` has no display set (block), so the margin-collapse note holds.
    Confirmed.
  - `EditSourceSettings.css:1-9`: flex column, `gap: var(--space-4)`, `margin-top: var(--space-4)`, no margin-bottom.
    `:17-22` `.edit-source-settings__tls` is a flex column with `gap: var(--space-2)`. Confirmed.
  - `SqlTlsWarning.css:2-12`: `margin-bottom: var(--space-3)`. Inside `.edit-source-settings__tls` (EditSourceSettingsSql.tsx:64-72)
    it is the last flex child, followed by the Row cap `IntegerField` in the form's 16 px column gap, which gives 8 px
    above and 12 + 16 = 28 px below. The arithmetic is consistent with the ticket's figures.
  - `SourceDetailPanel.css:239-250`: the paging warning repeats the same surface declarations. Confirmed. The paging
    warning also has `flex-wrap: wrap`, which the TLS warning does not, so a shared class has to keep that difference.
- AC coverage: AC1 is covered by Decision 1 and tasks 2.1/1.2, AC2 by Decision 2 and task 2.2, AC3 by Decision 5 and
  task 3.2. Each AC has a measurable acceptance signal: the 12 px delta, the "equal within 1 px" rule, and the
  bounding-box assertions.
- Consumers of `SqlTlsWarning` / `.sql-tls-warning`: `rg "SqlTlsWarning|sql-tls-warning" frontend/src` finds **three**
  render sites:
  `SourceDetailPanel.tsx:257`, `EditSourceSettingsSql.tsx:71`, **and `forms/SqlTab.tsx:195`** (the add-source modal,
  inside `.add-source-modal__field`, a flex column with `gap: var(--space-2)`, AddSourceModal.css:10-14). The
  artifacts never mention the third site.
- e2e location: `ls frontend/e2e` -> "No such file or directory". The Playwright root is the repo-root `e2e/`
  (`playwright.config.ts:2`). `rg pagingWarning e2e` and `rg tlsMode e2e` both return zero hits, so the "existing e2e
  seeding precedent" that Decision 4 tells the executor to find does not exist. The nearest real precedent is
  `e2e/hel1907-edit-source-settings.spec.ts`: it seeds through the API (connector + REST source on an unresolvable
  host) and reads/writes the DB with `psql` from `e2e/support/db.cjs`.

### Verdict: REFUTE

The diagnosis is correct, and the design is mostly sound and well bounded. Two planning defects would send the executor
down a wrong path or produce an unplanned visual change.

### Change Requests

1. **Account for the third `SqlTlsWarning` consumer (`frontend/src/features/sources/ui/forms/SqlTab.tsx:195`).**
   Decision 2 removes or changes `.sql-tls-warning`'s outer margin. That changes the spacing below the warning in the
   add-source modal's SQL tab, which is neither in scope, measured, nor listed in proposal.md "Impact"/"Non-goals".
   Proposal "Non-goals" also says nothing changes beyond what design.md measures. Revise design.md and proposal.md to
   name this consumer and decide one of two things: (a) its spacing stays pixel-identical (for example, the margin is
   removed from the component and owned by each placement), or (b) it changes deliberately, to a stated token value.
   Then add that modal state (warning shown, verify-TLS off) to the before/after measurements and the Playwright
   assertions (task 1.1 / 1.2 / 3.2), so the change is measured rather than an unseen side effect.
2. **Fix the e2e location and the seeding guidance in Decision 4 / task 1.2.** `frontend/e2e/` does not exist; specs
   live in the repo-root `e2e/`. "grep `pagingWarning` in `frontend/e2e/`" points at a missing directory, and the same
   grep at `e2e/` finds nothing either. Name the actual precedent (`e2e/hel1907-edit-source-settings.spec.ts`: API-seeded
   connector + REST source, `psql` helper) and state the seeding route for each state, so the executor does not invent
   one:
   - an insecure SQL source: how it is created given the guarded or unreachable host, or whether the stored
     `config.tlsMode` is set through `psql`;
   - a REST source with a stored paging warning: the real columns set through `psql`, or `page.route` interception of
     the data-sources list.

### Non-blocking notes

- Decision 2's default (TLS group gap goes from `--space-2` to `--space-4`) visually separates the warning from the
  toggle it qualifies. The escalation path offered is fine. An equally even alternative keeps the 8 px group gap and
  gives the group bottom spacing so the warning-to-Row-cap distance is also 8 px. That is not possible with the form's
  16 px column gap unless the group is restructured, so the default is reasonable.
- If the shared surface class (Decision 3) is done, keep the paging warning's `flex-wrap: wrap` as a modifier. The
  two current declaration sets are not identical.
