## Skeptic Report — design gate (fold-in re-gate, round 1 of revised plan, skeptic-design-4.md)

Scope: only the fold-in added on 2026-12-08: the new last AC in ticket.md, the "Fold-in (owner, 2026-12-08)" paragraph at the
end of design.md Decision 4, and tasks.md "Tests (fold-in)" 4.1/4.2. Reviewed at HEAD d36cdd5df9a8c8f9bba29ce98b35743320a35cee
with the uncommitted artifact edits (`git diff` on design.md shows only the fold-in paragraph added).

### What I verified (with evidence)

- **Which edit raises ConfirmInline.** `EditSourceSettings.tsx` `handleSave`: after `form.build()` with no errors and a
  non-empty patch, `isShapingPatch(patch) ? setPending(patch) : send(patch)`. `editSourceSettings.ts:67-77` `SHAPING_KEYS`
  include `endpoint` (REST) and `query` (SQL). So editing the REST "Endpoint path" (`#edit-source-endpoint`) or the SQL query
  (`#edit-source-query`, non-empty, else `Query is required.` at line 271) and clicking "Save settings" renders
  `<ConfirmInline>` in place of `.edit-source-settings__actions`. Both spec sources already seeded in
  `e2e/hel2010-source-warning-spacing.spec.ts` (REST with paging warning, SQL with `tlsMode: "insecure"`) can reach it.
- **Can it be left pending and cancelled without saving.** Yes: `patchSourceConfig` is only called from `send`, reached only
  via `onConfirm`. `onCancel` ("Back to editing") is `setPending(null)`; the form stays open, then the existing "Cancel"
  button (`onClose`) closes it. No PATCH occurs on that path. The plan's "do not confirm it ... then cancel so nothing is
  saved" matches the code.
- **Geometry is the same slot.** ConfirmInline is the last child of `section.edit-source-settings` (same position as the
  actions row); `.edit-source-settings` has only `margin-top`/`padding-top`, no bottom padding/margin
  (EditSourceSettings.css:1-9); `.ui-confirm-inline` (ConfirmInline.css) has no margin. The panel-slot rule from e15ffe17d
  (`SourceDetailPanel.css`, `.source-detail-panel > .edit-source-settings + .sql-tls-warning` / `+ .source-detail-panel__paging-warning
  { margin-top: var(--space-3) }`) is keyed to the form, not the actions row, so confirm-row bottom → warning top = 12 px is
  the correct expectation, and removing the rule should read 0 px exactly as the before-measurements did for the actions
  row. Red-first is therefore achievable; the design's "if it cannot be shown red" fallback should not be needed.
- **Panel slot ordering.** `SourceDetailPanel.tsx:249-269`: form, then SqlTlsWarning (stored insecure), then paging warning,
  as siblings of `.source-detail-panel`; the existing `PANEL_TLS`/`PAGING` selectors apply unchanged.
- **Scope.** No production code change; one e2e case plus a red .txt; AC is verifiable (a measured number with 1 px
  tolerance, at 1280 and 390). No contract impact. No contradiction with Decisions 1-4 (Decision 4 already preferred the
  form-level margin precisely because ConfirmInline replaces the actions row).

### Verdict: CONFIRM

### Non-blocking notes

- Scope the confirm-row selector to the form (e.g. `.source-detail-panel .edit-source-settings .ui-confirm-inline`) so no
  other ConfirmInline on the page can match.
- The adjacency rule has two selectors (TLS, paging). One warning satisfies the AC; measuring both (SQL query edit and REST
  endpoint edit) is cheap and pins both selectors, and makes the red mutation meaningful per selector.
- Assert "nothing saved" mechanically (e.g. no `PATCH /api/data-sources/` request observed, or the source's query/endpoint
  unchanged after close) rather than relying on not clicking confirm.
- After "Back to editing", assert the actions row is back before clicking "Cancel" (the button names differ: the confirm
  row's cancel is "Back to editing", the form's is "Cancel").
- At 390 px the long confirm label wraps; the gap is measured from the row's bounding box, so wrapping does not affect it,
  but the evidence screenshot for that state is worth capturing.
