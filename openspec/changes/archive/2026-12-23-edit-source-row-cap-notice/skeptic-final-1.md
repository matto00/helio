## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 42b5b530a0dcfec6d9feb9e85ada774fd3f8d78a against base 64907848335306dd1e8e8c8b78570093a48bb73d (live origin/main; the branch is
not behind it).

### What I verified (with evidence)

**Acceptance criteria**
- AC1: `EditSourceSettings.tsx` `send()` pushes `rowCapNoticeToast(result.rowCapNotice)` before `onClose()` on the no-`fetchError` branch. REST and
  Google Sheets both show the notice after the form closes (e2e, run by me).
- AC2: the only helper is the existing `rowCapNoticeToast`; just its doc comment changed.
- AC3: `rowCapNoticeToast` returns null without a notice; the jest guard passes. A tuning-only edit answers `plain(saved)`, which has no notice.
- AC4: seen with an unmocked answer from the running backend (keys `source`, `fetchError`): the banner shows, the form stays open, no toast is added.
- AC5: read in `SourceConfigEditService.scala`. BigQuery, GCS and S3 config edits are refused; every kind except REST and SQL gets a 400. SQL
  inference never sets `observedRowCount`, and paged REST withholds it. The push is keyed on the field, so no kind check can go stale.
- AC6: the diff has no backend main-code or schema file. The one backend file is a spec.
- `fetchError` and `rowCapNotice` cannot arrive together: the edit service's `recover` sets only `fetchError`, and the new backend guard checks both
  directions.

**Gates I ran**
- jest `EditSourceSettings` and `rowCapNotice`: 6 suites, 71 tests passed.
- Playwright on the lane DB, googleSheets on for the owner tier: hel2235, hel1907, hel2227, hel2225, 15 passed.
- eslint and prettier on the changed frontend/e2e files, and frontend `tsc --noEmit`: exit 0.

**Read, not re-run**
- Backend: the evaluator's raw sbt output (11 passed, new guard named) and the 8 `testFull` shard logs (all passed, 0 failed).
- Red and mutation evidence is raw runner output. The jest red run fails the 3 behaviour tests and passes the 2 guards. The e2e red run fails all
  6 tests. Four frontend mutations and one backend mutation each turn a named test red.

**UI, my own probe on port 7667 (light and dark, 1440x900 and 390x844)**
- One `toast--warning` card per edit, 340 px wide, same card as the Add source toast. No console errors.
- At 390 px the whole card ends at y=760 and the bottom nav starts at y=776, so it is clear by 16 px. This measures the card, which the e2e spec does
  not.
- The same notice twice stays one card; a different row count stacks a second card cleanly.
- The notice was injected into the real PATCH answer. No real over-cap read was seen in a browser (egress guard, no Google grant). The backend guard
  covers that half of the seam.

Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/skeptic/skeptic-desktop-light.png
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/skeptic/skeptic-desktop-dark.png
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/skeptic/skeptic-phone-light.png
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/skeptic/skeptic-phone-dark.png

### Verdict: CONFIRM

### Non-blocking notes
- The e2e layout test measures the message text, not the card. My probe shows the card clears the nav today; measuring `.toast` would guard it.
- Accepted in design D1: the text says "This source" without a name, so two notices for different sources look alike, and an older notice stays up
  after an edit that fixes it. The wording is the server's and out of scope.
- Outside this diff: at 390 px the source title in the detail header is clipped to its first letter ("O" for "Orders") beside the kind badge and the
  two buttons. This change touches no layout or CSS.
