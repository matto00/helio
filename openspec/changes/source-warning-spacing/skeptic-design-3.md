## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 4ede941cc0dc015cb609387ec34e8c751fea5f2f. The change dir is untracked, so the planning artifacts are the
whole change.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/source-detail-warning-spacing/HEL-2010`.
- **Panel slot (design Context, Decision 1).** I checked this against the source.
  - In `SourceDetailPanel.tsx:249-270` the order is `EditSourceSettings`, then `SqlTlsWarning`, then
    `.source-detail-panel__paging-warning`.
  - `.source-detail-panel` is block layout (`SourceDetailPanel.css:1-7`, no display set).
  - `.edit-source-settings` has no margin-bottom (`EditSourceSettings.css:1-9`). Its last child is
    `.edit-source-settings__actions` (`EditSourceSettings.tsx:122`).
  - Neither warning has a margin-top, so the 0 px gap is real.
  - The paging warning duplicates the TLS warning's surface declarations (`SourceDetailPanel.css:239-250` against
    `SqlTlsWarning.css:2-12`), as the ticket says.
- **Bottom gap after the component margin is removed.** Every block that follows a warning carries its own
  `margin-top: var(--space-3)`:
  - `.source-detail-panel__schema` (`SourceDetailPanel.css:153-157`)
  - `.source-detail-panel__empty-schema` (`:216-217`)

  So the warning-to-next-block gap stays 12 px when `.sql-tls-warning` drops its margin-bottom. Decision 2's claim that
  "the panel slot owns its gap" holds for the bottom edge as well. Decision 1(a)-(c) is achievable, for example with a
  `--space-3` margin-bottom on the form: it collapses with the schema section's 12 px margin-top, and the closed-form
  header margin is left alone.
- **Settings form (Decision 2).**
  - `.edit-source-settings__tls` is a flex column with `gap: var(--space-2)` (`EditSourceSettings.css:17-22`).
  - It holds the toggle and, when the source is insecure, the warning (`EditSourceSettingsSql.tsx:64-72`).
  - The next field is "Row cap" (`:74-81`).
  - The form's column gap is `--space-4`.

  The 8 / 28 px figures follow from these rules. The 16/16 target is well defined, with a 1 px tolerance.
- **Add-source modal claim, checked live.** Dev server on 7442 (start-servers.sh with the lane DATABASE_URL,
  `PASS servers`).
  - I loaded the real `AddSourceModal.css`, `SqlTlsWarning.css` and `forms/SqlTab.css` through Vite. Then I built
    `SqlTab.tsx:94,189-198`'s DOM: `.add-source-modal__form > .sql-tab > .add-source-modal__field`
    (toggle + `.sql-tls-warning`), then `p.add-source-modal__hint`.
  - I measured it with `getBoundingClientRect`:
    - before: `{above: 8, below: 20, mb: "12px", hintMt: "8px", tabDisplay: "block", fieldGap: "8px"}`
    - after `.sql-tls-warning { margin-bottom: 0 }`: `{above: 8, below: 8}`
  - The "before" numbers match round 2's live measurement of the real modal (8 / 20). That supports the harness
    being faithful.
  - So the claim holds: removing the margin alone gives 8 px above and 8 px below. No modifier class and no edit to
    `SqlTab.tsx` are needed.
  - Why it works: the warning is the last flex item in `.add-source-modal__field`, so its margin was adding to the
    field's height rather than collapsing. The hint's own `margin: var(--space-2) 0 0` (`AddSourceModal.css:126-130`)
    then becomes the whole gap.
  - `SqlTlsWarning` has exactly three consumers (grep): `SourceDetailPanel.tsx:257`, `EditSourceSettingsSql.tsx:71`
    and `forms/SqlTab.tsx:195`. All three are covered.
- **Test plan (Decision 4).**
  - `e2e/hel1907-edit-source-settings.spec.ts` and `e2e/support/db.cjs` exist, and `frontend/e2e/` does not.
  - V151 adds `paging_warning JSONB` and `paging_observed_at TIMESTAMPTZ`.
  - V155 exists, so the `jsonb_set` fallback has a precedent.
  - The plan is red first, with a mutation per CSS change, at 1280 and 390 px.
- **Placeholders, contradictions, scope.**
  - No TODO or TBD.
  - The proposal, design and tasks agree on 12 px (panel), 16/16 px (form) and 8/8 px (modal).
  - Each AC maps to a decision and a task: AC1 to D1 and 2.1, AC2 to D2 and 2.2, AC3 to D5 and 3.2.
  - `SourceListTable.tsx` and the backend are excluded.
  - No contract delta is needed, because this is CSS only.
- **Cleanup.** I deleted throwaway user `e6af435a-bb35-4ce1-928b-2556ccf4a2ac` by exact id (`DELETE 1`, then a
  count of 0). I stopped the servers with `stop-servers.sh` (`STOPPED ports=7442,10349`) and removed the harness DOM.

### Verdict: CONFIRM

### Non-blocking notes

- Decision 1(c) lists two unchanged gaps to assert: closed-form header to warning, and open form to schema with no
  warning. The plan should also assert **warning bottom to the next block (12 px)** with the form both closed and
  open. Removing `.sql-tls-warning`'s margin-bottom is exactly the change that could move this gap. It is 12 px today
  only because of the schema and empty-schema `margin-top`.
- The panel gap is measured from `.edit-source-settings__actions`. When a save is pending, `ConfirmInline` replaces
  that row. A form-level margin covers that case automatically. A margin keyed to the actions row would not.
- The modal's 8 px and the settings form's 16 px are different on purpose, and Decision 2 gives the reason. The
  final-gate visual check should still look at both side by side.
