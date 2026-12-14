## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: f929362e45a1431365b9c86998aedd5f69ea6d86. Base (live-resolved via `resolve-review-base.sh <wt> main origin`):
807db0274ab337473a20aa95263d522463400944 (= current main tip). Spawn-cwd guard: `READY ambient=.../scratch/driver
branch=bug/confirm-row-narrow-wrap/HEL-2054`.

### What I verified (with evidence)

- **Diff, read in full** (`git diff 807db0274...HEAD -- frontend/`): `ConfirmInline.tsx` wraps the two buttons in one
  `.ui-confirm-inline__actions` div (props, classes, aria-labels and the `ignoreRepeatClicks` guard unchanged);
  `ConfirmInline.css` adds `flex-wrap: wrap` on the row, a non-shrinking non-wrapping inline-flex pair with
  `gap: var(--space-2)`, `white-space: nowrap` on both buttons. The cycle-2 commit f929362e4 adds only
  `margin-inline-start: auto` on `.ui-confirm-inline__actions` inside `.pipeline-list-table__extra-cell`
  (PipelineListTable.css:124) and `.source-list-table__extra-cell` (SourceListTable.css:230). Tokens only, no
  hardcoded values. Two guards labelled as guards.
- **Scope of the list-row override is complete.** `grep ignoreRepeatClicks frontend/src`: only PipelinesPage.tsx:78 and
  SourcesPage.tsx:98 opt in, i.e. exactly the two list-row confirms covered by the override; no other caller carries the
  HEL-1605 double-tap guarantee. External selectors into the row (`RemovedPanelStackItem.css:14,46,51`) are descendant
  selectors and survive the new DOM level.
- **Auto margin is inert when the row fits.** In the extra cell the row is shrink-to-fit `inline-flex`; it only fills the
  cell width (and so has free space for the auto margin) when it wraps. Observed at 1280 px: pipelines confirm stays
  inline, pair directly after the prompt
  (ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/pipelines-1280-light.png).
- **e2e, re-run by me in full** (servers via start-servers.sh with the lane JDBC DATABASE_URL + DB_USER in the same
  command, `assert-phase.sh servers` -> `PASS servers`, `--workers=2`):
  `hel2054-confirm-row-narrow`, `hel2010-source-warning-spacing`, `hel1605-row-delete-confirm` (incl. I19),
  `hel1574-shell-rail-folders-and-phone`, `hel1574-shell-rail-rail-and-list` -> `32 passed (2.3m)`; HEL-2010 confirm
  row -> warning gap prints `12` for rest/sql x light/dark at 390 px. Further confirm-touching specs
  `hel1733-...-discard`, `hel1752-output-editor-footer-fit`, `hel1905-deleted-output-preview` -> `15 passed (49.9s)`.
  No failures, no flakes, no 429s.
- **Jest / lint / types / format** (`--maxWorkers=3`, ConfirmInline + PipelinesPage + SourcesPage + both list tables):
  `Test Suites: 15 passed, Tests: 112 passed`; `npm run lint` (max-warnings 0) clean; `npm run typecheck` clean;
  prettier check on all changed frontend/e2e files clean.
- **New e2e is not vacuous on the list-row path.** `expectDeliberateLayout(..., "right")` asserts the row wrapped
  (pair top > label top), pair top >= label bottom, one line box per label, page overflow <= 0, and the pair's right edge
  == row right edge; the settings confirm asserts left alignment.

### Acceptance criteria

1. **390 px labels on one line / deliberate stack — met, observed live.** Pipelines list at 390 dark: row 63 px, pair
   x 230-350 under the row's Delete (x 303-358), "Delete"/"Cancel" 1 line box each, `docOverflow` 0
   (ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/pipelines-390-light.png
   — filename mislabelled; the capture is the DARK theme, measured `theme: dark`). Light:
   ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/pipelines-390-light-real.png.
   375 dark: ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/pipelines-375-dark.png.
   Sources list 390 light:
   ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/sources-390-light.png.
   Reported caller (source settings "Save and re-read" / "Back to editing") at 390 light and dark, left-aligned pair on
   one line under the two-line prompt:
   ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/settings-390-light.png
   ref=/home/matt/Development/helio/.concertino/runs/HEL-2054/evidence/.concertino/scratch/HEL-2054/skeptic2/settings-390-dark.png
2. **Every caller at 390, no desktop regression.** I re-observed live the four sites the cycle-2 change can affect
   (pipelines/sources list, settings confirm) plus desktop pipelines; for the remaining sites, cycle 2 touches no rule
   that reaches them (the override is scoped to the two `*-list-table__extra-cell` ancestors), so the round-1 per-site
   evidence (after-table.md content values, read; skeptic-final-1 live checks) still stands for them. The only desktop
   height change remains UpsertSourceConfig (a fix: 3-line labels -> 1 line).
3. **Both themes, desktop and 390/375, against DESIGN.md.** Checked above. Intrinsic, width-driven wrapping complies with
   DESIGN.md's width-gated layout rule (`DESIGN.md:401-405`). No console errors on the pipelines page.

### Design judgment

- The list-row stacked pair at the line end reads as deliberate: it sits directly under the row's own Delete/Share
  column, so the confirm reads "answering the button you pressed", and it preserves HEL-1605's double-tap guarantee
  (I19 green). The settings confirm stays left-aligned, matching the sibling "Refresh source / Delete and re-upload"
  pair directly below it. The two alignments differ, but each matches its own surrounding layout (table actions column
  vs. form flow) and the reason is documented in both stylesheets; I judge this consistent, not off-pattern.
- Light/dark parity holds: same geometry, error-toned confirm and neutral cancel keep their contrast relationships.

### Verdict: CONFIRM

### Non-blocking notes

- `ConfirmInline.css`'s header comment says the stacked pair is "left-aligned"; two callers now override that. A short
  "(callers may align it, see the list tables)" would save a future reader a grep.
- The sources list table's squeezed headers/cells at 390 px (visible in sources-390-light.png) are pre-existing and
  are HEL-2051's scope, not this ticket's.
- Evidence hygiene: my first pipelines screenshot's filename says "light" but the capture is dark (disclosed above;
  no claim rests on the filename). No claim in this report rests on mtime ordering.
- Test residue: my throwaway user deleted by exact id via `deleteUsersAndFolders` (buildUserDeleteSql); servers stopped
  with stop-servers.sh (`STOPPED ports=7486,10393`).
