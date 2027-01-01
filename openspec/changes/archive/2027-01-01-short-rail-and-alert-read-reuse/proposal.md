## Why

The alerts inbox (HEL-517) made two browser checks fail. The side rail no longer fits a 400 px high window, so the page
scrolls. And every full page open now sends one or more extra requests, which pushed one fast test over the general
limit of 120 requests per user per minute: the eighth page open got 429 answers and showed no pipeline.

## What Changes

- **Rail:** in a window too short for the rail at its normal spacing, its gaps shrink. Buttons keep their size, and the
  logo is no longer squashed. With the list collapsed there is one more button, so a window of 440 px or less hides the
  logo in that state (owner's answer).
- **Alert check:** a page opened within 30 s of the last check in this browser shows that check's count and keeps its
  30 s rhythm, instead of checking again at once. The check's last answer is kept in `localStorage` for its user and
  removed at sign-out.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `app-shell-rail`: the rail fits a short window.
- `alert-inbox`: when a page that has just been opened reads the status, and from which time it announces.

## Impact

Frontend only: `AppRail.css`/`.tsx`, `useAlertInboxMonitor.ts`, one new small module for the kept answer, the sign-out
storage list, DESIGN.md §9. No API, schema, migration or environment change.

## Non-goals

- Raising the request limit, exempting a route from it, or adding a limiter.
- Reducing the other requests of a page open (12 on a pipeline page).
- Scrolling inside the rail; the bell's place, the message and the 30 s check.
