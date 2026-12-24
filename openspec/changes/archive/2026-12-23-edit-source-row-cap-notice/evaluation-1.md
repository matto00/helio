## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed HEAD ff272030f1c1abcadd6f5514bd7169673450b0d0 against base 649078483 (origin/main with HEL-568 merged in).

### Phase 1: Spec Review — PASS
Issues: none

- AC1: `EditSourceSettings.tsx` `send()` pushes the notice on the success branch before `onClose()`; REST and Sheets are covered in jest and e2e.
- AC2: the existing `rowCapNoticeToast` is reused; only its doc comment changed.
- AC3, AC4: covered by the two jest guards. I also saw AC4 with an unmocked backend answer (Phase 3).
- AC5, rechecked on the merged tree: `SourceConfigEditService` refuses BigQuery, GCS and now S3 config edits (403 flag off, 400 otherwise);
  other kinds get the 400 `case _`; a tuning-only edit returns `plain(saved)`. `observedRowCount` is set for REST in `RestSchemaInference` and
  by the BigQuery types, never by SQL. The form is the only production caller of `patchSourceConfig`.
- AC6: no backend main-code or schema change. `openspec validate --strict` passes. `CONSTRAINTS` is empty.

### Phase 2: Code Review — PASS
Issues: none

Gates I ran on the merged HEAD:

| Gate | Result |
| --- | --- |
| lint, format:check, typecheck, check:e2e-types, frontend build | exit 0 |
| jest `features/sources` and `toast` | 98 suites, 939 tests passed |
| jest `EditSourceSettings` (includes the new file) | 4 suites, 62 tests passed |
| `SourceConfigEditReinferSpec` | 11 passed, new guard included |
| check:openspec, check:e2e-user-cleanup, check:e2e-evidence-paths, check:scala-quality | exit 0 |

Not run by me: the full frontend jest suite and `sbt testFull` (the orchestrator scoped the backend to the one changed, test-only spec; CI runs
the rest).

- Red and mutation evidence is raw runner output. The jest red run fails the three new-behaviour tests and passes the two guards; each of the
  four frontend mutations and the backend one turns a named test red. I read these files and did not repeat the mutations.
- C12 disclosure noted: the hook refuses red jest tests, so the red run is committed in aa5b927cd and the jest file lands in fe926993e. No
  skipped hook was reported.
- All touched files are under 400 lines.

### Phase 3: UI Review — PASS
Issues: none

- e2e on the lane DB: hel2235, hel1907, hel2010, hel2054, hel2227, hel2225: 24 passed.
- Separate probe against the running app:
  - Unmocked failed re-read: the banner shows, the form stays open, 0 toasts.
  - Notice (injected into the real PATCH answer): toast visible at 1440, 1100, 768, 390 and 320 px, inside the viewport, no horizontal scroll.
  - Still visible after 9 s; the "Dismiss notification" button dismisses it with Enter.
  - No console errors.
- Announced through the always-mounted polite `role="status"` region, the same one the Add source toast uses.
- Screenshots viewed: desktop light and phone dark. The phone toast clears the bottom nav.
- Limit: no real over-cap read was seen in the browser (egress guard, no Google grant). The backend guard covers that half of the seam.

Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/eval-e2e.txt
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/desktop-light.png
- /home/matt/Development/helio/.concertino/runs/HEL-2235/evidence/e2e-evidence/HEL-2235/phone-dark.png

### Overall: PASS

### Non-blocking Suggestions
- `design.md:16` and `:79` still say "S3, if HEL-568 lands", and the proposal's Non-goals omit S3. HEL-568 is now merged and S3 edits are refused,
  so the text can state that as fact.
- `e2e/hel2235-edit-source-row-cap-notice.spec.ts`, layout tests: the box measured is the message text, not the toast card, so the card's padding
  could overlap the nav unnoticed. Measuring the card would be stricter.
