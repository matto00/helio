## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `c312a611c138e8195c022ba5cabb8edf996a8a21`: a merge of origin/main (HEL-2130) on top of implementation commit
`ce024b6b6`. Base resolved live with `resolve-review-base.sh` (main/origin): `50e385fac`. The merge's non-openspec delta
since `ce024b6b6` is CI and e2e DB-guard files only (`git diff --stat ce024b6b6 c312a611c`), with no frontend change. The
evaluator reviewed `ce024b6b6`, so I re-ran the gates on the merge head myself.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY`. I read and followed lane-constraints.md.
- **Gates, fresh runs on c312a611c** (after `npm ci`):
  - `npm run lint`: exit 0.
  - `npm run typecheck`: exit 0.
  - `npm run format:check`: "All matched files use Prettier code style!"
  - Changed-area jest (resourceNames, summaryFormat, ProposalReview*, PatchSetReview*, PipelineProposal*,
    CombinedProposal*, ReviewDetails*, proposalPanelSummary, createSummary): 24 suites and 208 tests passed, 3 workers.
- **e2e, fresh run:**
  - Command: `e2e/hel2042-proposal-review-summary.spec.ts` against the lane servers (7474/10381, lane DB `helio_hel2042`
    exported in the same command, `--workers=2`).
  - Result: **16 passed (1.3m)**. Teardown deleted 16 of 16 users.
  - Path: the real assistant handoff, with real seeded Output, panel and source ids.
  - The spec asserts that the dialog's visible text has none of those ids, no timestamp, no "Mapping", no mapping text,
    no `{"` and no "not found".
  - It also checks that Show details opens with Enter, shows the raw id and closes with Space, and that the page and
    dialog do not overflow.
  - At 390px it checks the 44px `::after` expander.
- **AC1, readable summary:** each screen shows what the item is, its name and the fields that matter.
  - Dashboard and combined panel rows: title, plain type (`fieldLabel`), bound Output by name, applied extras
    (`panelSummaryRows`) and layout as words (`ProposalReview.tsx`, `CombinedProposalReview.tsx`).
  - Pipeline steps and sources: `<dl>`s from `summaryFields` (`PipelineProposalSummary.tsx`).
  - Patch set: header reads like "Update panel · <name>". Updates list `changedFieldPaths` rows before → after, with
    nested paths. Creates list `summaryFields`; deletes read "Removes …" (`PatchSetEditRow.tsx`).
  - Screenshots inspected (persisted):
    - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/dashboard-light-1280.png`:
      shows Output "Orders table", Layout "Column 1, row 1 · 6 × 4", and Content "Reviewed by a person".
    - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/combined-dark-1280.png`:
      shows "Existing data source: HEL-2042 feed combined 1280 dark", "Conditions: amount >= 100" and
      "This pipeline's own output".
    - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/patch-light-1280.png`:
      header "Update panel · Orders (HEL-2042 review)" and row "Title: Orders → Orders (HEL-2042 review)".
    - `/home/matt/Development/helio/.concertino/runs/HEL-2042/evidence/e2e-evidence/HEL-2042/pipeline-dark-390.png`:
      shows "An existing data source" (D2a, no new request on this route) and readable step settings.
- **AC2, noise hidden:**
  - `isHiddenField` drops bookkeeping keys and unknown `*Id` keys at every depth. Reference keys are named through
    `referenceText`, never printed as raw ids.
  - Both dashboard reviews filter on `INERT_PROPOSAL_PANEL_FIELDS`, the nine fields. I cross-checked it against
    `schemas/dashboards/dashboard-proposal.schema.json` (chartType, xAxisLabel, yAxisLabel, seriesColors and sort are
    each described as "Legacy field, decoded but never applied"; fieldMapping, aggregation, label and unit are
    deprecated).
  - The Mapping row is removed in both reviews.
  - The "not found" warning is gated on `outputsStatus === "succeeded"` (D2b).
- **AC3, Show details:**
  - `ReviewDetails.tsx` is a real `<button>` with `aria-expanded` and `aria-controls`.
  - The region is not mounted while collapsed.
  - The raw JSON goes through `redactSecrets`.
  - I checked live in the shared MCP browser on port 7474 (combined DEV fixture): after the click
    `aria-expanded="true"` and page overflow was 0. The open JSON scrolls inside the modal.
  - Screenshot (scratch only, not load-bearing): `/home/matt/Development/helio/.concertino/scratch/HEL-2042/skeptic-final-combined-details-open.png`.
- **AC4, all four kinds:** covered by jest per surface and by the e2e matrix (4 kinds × 2 widths × 2 themes), all green.
- **AC5, shared formatter:**
  - All additions live in `frontend/src/shared/resourceNames/` (`fields.ts`, new `summaryFields.ts`, `ids.ts`, exported
    from `index.ts`).
  - The old local `formatFieldValue`, `changedFields`, `jsonBlock` and `summarizeConfig` helpers are deleted.
  - Grepping the review folders for `formatFieldValue|JSON.stringify` finds only `ReviewDetails`'s raw pretty-print,
    which is intended. There is no forked formatter.
- **HEL-2154:** `PipelineProposalReviewPage.tsx` only adds `useAppSelector(selectStoreNameIndex)`, with no dispatch and no
  new request. Only the dashboard and combined pages add the idle-guarded `fetchAllOutputs` / `fetchSources` (D2a).
- **File length:** the largest created or grown non-test file is `PatchSetReviewPage.tsx` (302 lines), and the largest
  test file is 343. All are under 400.
- **Light/dark parity:** I inspected both themes. Only `--app-*`, `--space-*` and `--text-*` tokens are used, with no new
  colours. Summary rows reuse each screen's existing `__meta-row` `<dl>` styles.
- **Cleanup:**
  - I deleted my MCP user `39c5a44a-fa28-41d7-b85c-7251ae18d06b` with `buildUserDeleteSql` by exact id; a count query
    returned 0.
  - I stopped the servers with `stop-servers.sh` (`STOPPED ports=7474,10381`).
  - I left the browser on `about:blank`.

### Verdict: CONFIRM

### Non-blocking notes

- The "Show details" toggle is plain muted text with no chevron. The app's other disclosures use the
  `shared/ui/disclosureSummary.css` recipe (chevron on `::before`). A button is justified here because the spec needs
  the region unmounted while collapsed and needs `aria-controls`. Composing the same chevron look on the button, rotated
  on `[aria-expanded="true"]`, would make the affordance more obvious and match its siblings. This is polish, not a
  defect.
- In the e2e, the combined case asserts `/existing data source/i`, which also matches the unnamed fallback. The jest page
  test proves the named form, and my combined screenshot shows the name, but the e2e assertion could be tightened to
  `feed.sourceName`. The evaluator noted the same.
- `helio-mcp/src/apiTypes/panels.ts` keeps the `sort` comment "derived into config.timelineOptions.sort", which the
  schema contradicts (legacy, never applied). This is optional to fix.
- "Attached to" wraps to two lines in the pipeline Output `<dl>` even at 1280px, because the dt column is narrow. This
  predates the change and is cosmetic.
