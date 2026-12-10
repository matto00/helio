## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4ede941cc0dc015cb609387ec34e8c751fea5f2f. The change dir is untracked and no code has changed yet.
I measured the live app on the lane servers: `start-servers.sh` with the lane `DATABASE_URL`, dev 7442 / backend
10349, `assert-phase.sh servers` -> `PASS servers`. I used a throwaway user, `hel2010-skeptic-*@example.test`, and
one SQL source, which I created and then deleted by exact id (`DELETE` -> 204).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/source-detail-warning-spacing/HEL-2010`.
- Round-1 CR2 (e2e location and seeding) is resolved. Decision 4 names the repo-root `e2e/`, the hel1907 precedent,
  and a seeding route for each state. I checked the SQL route live: `POST /api/sources` with
  `host: hel2010-guard.invalid, tlsMode: "insecure"` -> `201` with
  `fetchError: "Egress refused: Could not resolve host ..."` and stored `tlsMode: "insecure"`. This is the route the
  design names first, so its fallback is not needed. V151 (`paging_warning` JSONB, `paging_observed_at`) exists as
  cited.
- **Source detail panel, live, 1280 px, insecure SQL source.** These were measured with `getBoundingClientRect` and
  all match design.md:
  - form closed: header -> warning 8 px; warning -> `.source-detail-panel__empty-schema` 12 px (collapsed margins)
  - form open: `.edit-source-settings__actions` is the form's last child; actions -> warning **0 px**
  - in-form TLS group: toggle -> warning **8 px**; warning -> next `.ui-form-field` (Row cap) **28 px**
- **Round-1 CR1 (third consumer) is NOT correctly resolved. The add-source modal's geometry in design.md is wrong.**
  Live measurement, SQL tab, Verify TLS toggled off, 1280 px:
  ```
  tabClass: "sql-tab", tabCS.display: "block", gap: "normal"   (parent: add-source-modal__form)
  fieldCS: display flex, gap 8px
  toggleBottom_to_warnTop: 8
  warnBottom_to_hintTop: 20        (warning margin-bottom 12 + hint margin-top 8)
  prevFieldBottom_to_fieldTop: 0
  hintCS.mt: 8px
  ```
  design.md Context says the TLS field sits "within `.add-source-modal__form` (`gap: var(--space-4)`) ... 8 px above,
  12 + 16 = 28 px below". That is false. Every SqlTab field is wrapped in `<div className="sql-tab">`
  (SqlTab.tsx:94). That div is plain block layout: SqlTab.css only styles `.sql-tab__actions-group` and a
  media-query rule. So the form's 16 px gap never reaches these fields, and the real figures are 8 px above and
  20 px below. The next block, `.add-source-modal__hint` (AddSourceModal.css:126-130), has `margin-top: var(--space-2)`.
  Under the planned change (TLS field modifier with gap `--space-4`, warning margin removed), the result would be
  16 px above and 0 + 8 = **8 px** below. That is still uneven, and Decision 4(b)'s "TLS warning bottom -> next block
  top == 16 px" assertion would stay red after implementation. The executor would then have to improvise a spacing
  decision the gate never reviewed.
- Wider context the design misses: in the SQL tab the sibling fields (Dialect, Host, Port, Database, Username,
  Password) stack **flush, 0 px apart**. The screenshot shows labels sitting directly under the previous input:
  `/home/matt/Development/helio/.concertino/runs/HEL-2010/evidence/openspec/changes/source-warning-spacing/evidence/skeptic-design-2-modal-sqltab-before.png`.
  A 16/16 px TLS block inside a flush stack would be the only spaced field in the tab, which reads as a mistake.
- Everything else from round 1 still holds. There are no placeholders, and `skip_specs: true` is justified (CSS
  only). Each AC maps to a Decision and a task with a measurable signal. Decision 1(c) guards the closed-form 8 px
  and the open-form -> schema 12 px gaps, which I measured as described. Removing the warning's `margin-bottom` keeps
  warning -> next at 12 px on the panel, because every next sibling (`__schema`, `__empty-schema`, `__preview`)
  carries `margin-top: var(--space-3)` (SourceDetailPanel.css:153-157, 216-217).

### Verdict: REFUTE

The panel and settings-form plan is sound and grounded. The add-source modal part, added to answer round-1 CR1,
rests on a wrong layout premise. Its stated target (16/16 px) cannot be reached by the planned mechanism, and its
red-first assertion would fail after implementation.

### Change Requests

1. **Correct the add-source modal geometry in design.md Context and proposal.md "What Changes".** `SqlTlsWarning`
   in `forms/SqlTab.tsx:189-196` sits in a `.add-source-modal__field` inside the block-layout `.sql-tab` div
   (SqlTab.tsx:94), not directly in `.add-source-modal__form`'s flex gap. Today it is 8 px above and 20 px below
   (12 px warning margin plus 8 px `.add-source-modal__hint` `margin-top`), and the SQL tab's fields stack 0 px
   apart. Replace "12 + 16 = 28 px" with these measured values.
2. **Re-decide the modal treatment in Decision 2 against the real layout, and name the mechanism and target
   exactly.** Choose one of these and state it:
   - (a) Make the SQL tab's own field stack use the form rhythm. For example, give `.sql-tab` `display: flex;
     flex-direction: column; gap: var(--space-4)`, or equivalent. This also fixes the flush fields, the hint keeps or
     drops its 8 px margin as stated, and you name the resulting toggle -> warning and warning -> hint values (both
     equal tokens). This widens scope to every SQL tab field. State that and add those fields' before/after gaps to
     the measurements.
   - (b) Keep the scope to the TLS field. Pick a gap that is actually even given the hint's 8 px margin, for
     example a TLS-field modifier plus a `.add-source-modal__field--tls + .add-source-modal__hint` margin rule, and
     state the resulting equal value. Note in Planner Notes that the flush sibling-field stack is pre-existing and is
     filed as a follow-up under the CONTRIBUTING.md follow-up policy.
   Either way, the modal value does not have to equal the settings form's 16 px, but the design must say which value
   it is and why it is consistent with the surrounding stack.
3. **Make Decision 4(b) / task 1.2 assert the modal's real next block and value.** The next block is
   `#sql-role-hint`, and the asserted value is the one chosen in CR2. Add an unchanged-gap assertion for at least one
   non-TLS SQL-tab field pair under option (b), or the new 16 px value under option (a), so a side effect on the
   field stack is measured rather than unseen.

### Non-blocking notes

- The ticket's "other blocks have a 12 px gap" is not universal: header -> content is 8 px (`.source-detail-panel__header`
  `margin-bottom: var(--space-2)`). Decision 1(c) correctly preserves it. Leave it as is.
- If Decision 3's shared surface class is done, keep the paging warning's `flex-wrap: wrap` (round-1 note, still
  applies).
- Clicking the TLS toggle with Playwright: the `input[role=switch]` is covered by `.ui-toggle__track`, and a direct
  click times out. Click the label, or use `getByRole("switch").check({force})` or similar, in the new spec.
