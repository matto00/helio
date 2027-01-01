## Files

- `frontend/src/features/alerts/state/lastAlertStatus.ts` - new: the kept last status read, cleared at sign-out
- `frontend/src/features/alerts/hooks/useAlertInboxMonitor.ts` - a page open waits out a kept read; first read from a cancellable timer
- `frontend/src/features/alerts/state/alertInboxSlice.ts` - own actions put their answered count into the kept read
- `frontend/src/features/alerts/hooks/useAlertInboxMonitor.test.tsx` - new cases for the kept read; `mount()` gains `auth`
- `frontend/src/features/alerts/README.md` - the kept check
- `frontend/src/shared/session/sessionStorageAllowlist.ts` - `helio.lastAlertStatus`, cleared by its hook
- `frontend/src/app/shell/AppRail.css` - compact step for short windows, logo never shrinks, avatar focus ring above its neighbour; with "Expand list" the unfocused logo is hidden at 440 px or less (D2)
- `frontend/src/app/shell/AppRail.tsx` - `app-rail--with-expand` when "Expand list" is shown; a commit on the logo's blur places the active highlight again
- `e2e/hel1574-shell-rail-rail-and-list.spec.ts` - one `@layout` case for the short rail
- `DESIGN.md` - the rail in a short window

## Root causes and probes

- Missing label: one full page open per pipeline spent one to two inbox reads of the user's 120 requests per 60 s.
  Probe: `--trace on` run of the unchanged hel1628 test, read with the run's `trace-requests.cjs`.
  Output: `requests-before.txt` (429 from +29.6 s on), `requests-after.txt` (no 429).
- Page scroll at 1280x400: the rail needs 460 px. Probe and output: `red-rail.txt` (logo 20 px, page scroll 28 px).

## Request counts (hel1628, "the four label cases")

| Run    | Inbox reads sent | Charged requests sent        | Span of charged requests |
| ------ | ---------------- | ---------------------------- | ------------------------ |
| before | 18 (2 got 429)   | 131 (120 answered, 11 got 429) | +3.3 s to +29.6 s (cut short) |
| after  | 1                | 115 (no 429)                 | +2.2 s to +24.8 s        |

Charged = all rows minus the 5 sent without a session and the `/sample` calls the test answers itself.

## Beyond the plan

- The browser case also measures 461 px with the list collapsed: at 440 px the 460 px rule applies anyway, so only a
  height between 461 and 508 px can fail without the 508 px rule.
- `flex-shrink: 0` is covered by the focused logo at 400 px with the list collapsed: the one state where the logo is
  shown in a window the rail cannot fit.
- Red run of the D2 case: `red-logo.txt`. Without the D2 rule, without the commit on blur, and without `flex-shrink`,
  the case is red.
- The avatar's focus ring lies outside its button and a hovered Settings button painted over it once the gap closed.
