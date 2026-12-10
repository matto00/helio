## Context

Grounded in the files on `main` at 4ede941cc:

- `SourceDetailPanel.tsx` (lines ~248-266): after the header, `<EditSourceSettings>` (when open), then
  `<SqlTlsWarning />` (insecure SQL source), then `.source-detail-panel__paging-warning` (REST source with a paging
  warning). `.source-detail-panel` is block layout (not flex), so vertical margins between these siblings collapse.
- `EditSourceSettings.css`: `.edit-source-settings` is a flex column, `gap: var(--space-4)`,
  `margin-top: var(--space-4)`, **no margin-bottom**; its last child is `.edit-source-settings__actions`
  (Save/Cancel). Neither warning has a `margin-top`, hence the 0 px gap below the actions row.
- `SqlTlsWarning.css`: `.sql-tls-warning` has `margin-bottom: var(--space-3)`. Inside the form it is the last child
  of `.edit-source-settings__tls` (flex column, `gap: var(--space-2)`), so in a flex context its margin does not
  collapse: 8 px above (group gap) vs 12 px margin + 16 px form gap = ~28 px below.
- A third `SqlTlsWarning` consumer: `forms/SqlTab.tsx:~195`, the add-source modal's SQL tab, inside
  `.add-source-modal__field` (flex column, `gap: var(--space-2)`) inside the **block-layout** `.sql-tab` div
  (SqlTab.tsx:94), not directly in `.add-source-modal__form`'s flex gap. Its next sibling is `#sql-role-hint`
  (`.add-source-modal__hint`, `margin-top: var(--space-2)`). Measured by the round-2 design skeptic: 8 px above the
  warning, 12 (warning margin) + 8 (hint margin-top) = 20 px below. The SQL tab's fields otherwise stack 0 px apart
  (pre-existing, out of scope — see Planner Notes).
- `.source-detail-panel__paging-warning` (SourceDetailPanel.css:239) duplicates the same surface declarations
  (`gap`, `margin-bottom`, `padding`, `background`, `color`, `border-radius`, `font-size`).

## Goals / Non-Goals

Goals: AC1 (token gap from Save/Cancel, both warnings identical), AC2 (even spacing around the TLS warning in the SQL
form), AC3 (verified in the running app, both themes, against DESIGN.md). Non-goals: see proposal.md.

## Decisions

1. **Panel slot gap after the form.** The open form must be followed by a `--space-3` (12 px) gap before the next
   block. Preferred mechanism: give the panel-slot warnings (or the form itself) a token margin so the gap is owned by
   the panel layout, not by `SqlTlsWarning`'s component CSS. The executor picks the narrowest mechanism that (a)
   yields exactly 12 px between the bottom of `.edit-source-settings__actions` and the top of either warning, (b)
   yields the same value for both warnings, and (c) does **not** change the measured gap between the closed-form
   header and a warning, nor between the open form and the schema section when no warning is shown — unless the
   before/after measurements show that gap was itself off-token, in which case it is stated in Planner Notes.
   Because the panel is block layout, margin collapsing must be accounted for in the measurement, not assumed.
2. **No outer margin leaking into the form.** The TLS warning inside `.edit-source-settings__tls` must not carry the
   panel-slot margin. AC2 "even" means the distance from the toggle's bottom edge to the warning's top edge equals
   the distance from the warning's bottom edge to the next field's (Row cap) top edge, within 1 px, and both are a
   spacing-scale token value. Default choice: the warning has no outer margin in the form, and the TLS group's
   inner spacing matches the form's column gap (`--space-4`) so both sides are 16 px; if the executor finds DESIGN.md
   argues for keeping the warning visually grouped with its toggle, it may escalate rather than choose silently.
   **The add-source modal's SQL tab (third consumer) changes deliberately, scoped to the TLS field only** (round-2
   option (b)). Mechanism: removing the component's outer margin is the whole change there — no modifier class and
   no `SqlTab.tsx` edit. Result: toggle → warning stays 8 px (the field's `--space-2` gap) and warning → `#sql-role-hint`
   becomes 8 px (the hint's own `margin-top: var(--space-2)`; `.sql-tab` is block layout, and the warning now has no
   margin to collapse with or add to it). Even at 8/8 px (was 8/20). The modal value differs from the settings form's
   16 px on purpose: each matches its own surrounding stack (the modal field's label → control rhythm is
   `--space-2`; the settings form's column rhythm is `--space-4`). Every other SQL-tab gap is unchanged and is
   asserted unchanged. Removing the component's outer margin is therefore safe at all three sites: the panel slot
   owns its gap (Decision 1), the settings form owns its gap (above), and the modal's existing 8 px rhythm already
   spaces it.
3. **Shared warning surface (optional).** If a single shared class (e.g. in an existing shared stylesheet or one of
   the two files) removes the duplicated surface declarations with no computed-style change to either warning
   (verified by the same computed-style assertions in both themes), do it in this PR. If it grows beyond a handful
   of lines or touches unrelated consumers, do not do it; list it in the PR body instead.
4. **Tests.** Red first (C12): a new Playwright spec in the repo-root `e2e/` directory (`playwright.config.ts`;
   `frontend/e2e/` does not exist; jsdom computes no layout, so jest cannot measure gaps). Precedent:
   `e2e/hel1907-edit-source-settings.spec.ts` (API-seeded connector + REST source on an unresolvable host, `psql`
   from `e2e/support/db.cjs`, cleanup by exact id). Seeding route per state:
   - **REST source with a paging warning:** create the connector + REST source exactly as hel1907 does, then set the
     real columns by exact id through `psql`: `paging_warning` (JSONB, V151; copy the shape the backend writes, from
     `DataSourceRepository`/V151) and `paging_observed_at`. Fallback only if the column shape proves impractical:
     `page.route` on the data-sources list response injecting `pagingWarning`.
   - **Insecure SQL source:** create via `POST /api/sources` with an unreachable host and `config.tlsMode:
     "insecure"` (the executor verifies create saves with a `fetchError` rather than refusing; if it refuses, insert
     with `tlsMode: "verify"` absent and set `config` via `psql` `jsonb_set(config,'{tlsMode}','"insecure"')` by
     exact id, as V155 does).
   - **Add-source modal SQL tab:** open the modal, choose SQL, untoggle "Verify TLS certificate" — no seeding. The
     switch input is covered by `.ui-toggle__track`, so a direct click times out: click the label, or
     `getByRole("switch").uncheck({ force: true })`.
   Assertions (bounding-box deltas, 1 px tolerance): (a) `.edit-source-settings__actions` bottom → warning top ==
   12 px, for the TLS warning and the paging warning; (b) in the settings form, toggle bottom → TLS warning top ==
   TLS warning bottom → Row cap field top == 16 px; (c) in the modal, toggle bottom → TLS warning top == TLS warning
   bottom → `#sql-role-hint` top == 8 px, plus at least one non-TLS SQL-tab field pair asserted at its unchanged
   measured value. Also assert the unchanged gaps of Decision 1(c), plus warning bottom → next block (12 px) with
   the form closed and open (design-gate round 3 note). Prefer a form-level margin over one keyed to the actions row,
   since `ConfirmInline` replaces that row while a save is pending.
   **Fold-in (owner, 2026-12-08):** add one e2e case for that pending-save state: open the settings form on a source
   that shows a warning, make an edit that triggers the `ConfirmInline` prompt (find which edit does in
   `EditSourceSettings.tsx`/`useEditSourceSettings`; do not confirm it), and assert confirm-row bottom → warning top
   == 12 px (1 px tolerance), then cancel so nothing is saved. Red first where possible: with `e15ffe17d`'s
   `SourceDetailPanel.css` adjacency rule removed (or the CSS of `7313a1567` in place) the case must read 0 px; if it
   cannot be shown red, state that it pins a measured value. No production code changes in this fold-in.
   Run at desktop (1280) and phone (390) widths. Mutations: revert each CSS change individually and confirm the
   matching assertion goes red. All DB access with the lane `DATABASE_URL` exported.
5. **Evidence.** Before/after computed-box measurements (desktop 1280 and phone 390 widths, light and dark) and
   screenshots committed under the change dir (`.txt`/`.png`), plus a visual-cohesion check against the running app.

## Risks / Trade-offs

- Margin collapsing in the block-layout panel can make a "fix" pass in one state and shift another; mitigated by
  Decision 1(c) measurements in each state (form open/closed, warning present/absent).
- Paging-warning seeding may be awkward in e2e; if no precedent exists, a route-intercepted response
  (`page.route`) for the source list is acceptable since this is a pure layout test.

## Planner Notes

- Self-approved: `skip_specs: true` — no requirement changes, pure styling.
- Self-approved: the red-first test task precedes implementation in tasks.md, deviating from the template's
  "tests at the end" rule, because the run's standing constraint C12 requires a committed red run first.
- The add-source modal's SQL tab fields otherwise stack 0 px apart (block-layout `.sql-tab`); pre-existing and out
  of scope here. Raised at Delivery through the follow-up triage escalation (CONTRIBUTING.md follow-up policy), not
  fixed in this PR.
- `SourceListTable.tsx` is out of bounds (HEL-2012). Any file created or grown past ~400 lines is split in this PR.
