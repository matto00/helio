## Why

Alert rules are evaluated and their events stored, but nothing shows a fired alert to its owner.

## What Changes

- A new table `alert_inbox_entries` (V181) holds, per alert event, when it was delivered, read, dismissed and
  announced. The entry is written in the same transaction as the event, so a stored alert is never missing from the
  inbox.
- A dispatcher for channels outside the database (email, push later) is told after the event is stored, without being
  waited for. This change registers none.
- A new API `/api/alert-inbox`: status (unread count), list, read, read-all, dismiss, announce.
- An Alerts page at `/alerts`: a bell with the unread count at the foot of the desktop rail; on the phone the count on
  the Me tab and an "Alerts" entry in its menu.
- A short message when an alert fires while the app is open, shown by one tab only.
- Concurrent evaluations of one rule are serialised, so one breach never stores two active events.

## Capabilities

### New Capabilities

- `alert-inbox`: the in-app inbox, its read state, the API, the page and the live message.

### Modified Capabilities

- `alert-evaluation-engine`: reports newly fired alerts to delivery without awaiting it.
- `alert-event-persistence`: the firing upsert says whether the alert newly fired, and is serialised per rule.
- `app-shell-rail`: the rail foot gains Alerts.
- `mobile-bottom-nav`: the Me tab shows the count and its menu leads to Alerts.

## Non-goals

- Email, push, channels per rule, the rule builder, alert history, snooze and acknowledge controls.
- Limits for a rule that keeps resolving and firing again (each is a new alert; the message is grouped).

## Impact

Backend alerts package, route tree, V181; frontend shell, a new `features/alerts`, and the run stream's listeners.
