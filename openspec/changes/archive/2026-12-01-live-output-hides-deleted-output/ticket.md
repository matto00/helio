# HEL-1905: Live Output preview still shows a deleted Output after a refused draft save

## Description

origin_kind: followup
origin_ticket: HEL-1895

When a whole-draft pipeline save is refused, the Live Output preview goes stale: it still shows an Output that the draft
deleted. Seen during HEL-1895's visual check. The path was: an insight Output reads saved Output X, the same draft
deletes X, then Save & run is refused.

## Acceptance criteria

- After a refused save, the Live Output preview matches the draft as it stands: an Output the draft deleted is not
  shown.
- Red-first test on main (jest or e2e), failable by mutation.
- Visual check against the running app in both themes (DESIGN.md), phone width too if the preview renders there.

## Agent notes

- HEL-1895's evidence has the repro steps and screenshots: `.concertino/runs/HEL-1895/evidence/` in the main checkout
  (`zz-hel1895-visual.spec.ts.txt` is the throwaway repro spec; `existing-light-page.png` shows the stale column).
- The draft preview client is `frontend/src/features/pipelines/services/draftPreviewClient.ts` and
  `draftPreviewScheduler.ts`. Check whether a refused save skips a preview refresh, or whether the preview keeps the
  deleted Output's last rows, or something else. Root cause must be probe-confirmed before any fix (systematic-debugging).
- If the fix needs a product call (e.g. what the preview should show for a deleted Output), escalate; overnight the lane
  parks for the morning.
