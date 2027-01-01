# HEL-517: In-app alert inbox / notification center (delivery channel + live toast)
## Description

When an alert fires, its owner sees it in an inbox inside Helio, and as a short message if the app is open.

**Why:** Alert rules are evaluated and events are stored, but nothing shows them to anyone (`read from code`). The inbox is the first way to deliver an alert; email and push come after it.

## Done when

- A fired alert appears in the inbox as unread, and the app's navigation shows how many are unread.
- Marking an alert read lowers the count. Dismissing it removes it from the list. Neither changes whether the alert is still firing.
- With the app open, a newly fired alert shows a short message without a reload, once, also with several tabs or server instances.
- An alert that fires again while it is still active does not flood the inbox or the screen.
- Another user never sees the alert, its name or its count. Tests cover both the service and the database rules.
- The inbox works on a phone and with the keyboard, and has an empty, a loading and an error state.
- Email and push can be added later without changing how the engine reports an alert.

## Must not

- Slow down or fail a pipeline run because delivering an alert is slow or fails.
- Out of scope: email (HEL-532), push, the rule builder (HEL-559), alert history, snooze and acknowledge controls, a choice of channels per rule (HEL-543).

**Decide:** none
**Surfaces:** auth and permissions, migrations

## Agent notes (as of 000886961, not binding)

- A rule watches an Output (`targetOutputId`), not a data type. `AlertEvent` has the states firing, acknowledged, snoozed and resolved (`AlertEventStateMachine`). There is no read or dismissed state.
- `/api/alerts` already has list, get, acknowledge, snooze and resolve (`AlertEventRoutes`). Nothing in the frontend uses it.
- `AlertEvaluationService` stores the event; there is no delivery step.
- Live run events already reach every tab and server instance (HEL-1168, `PipelineRunNotifyBus`, `PipelineRunRegistry`).
- Toasts are in `frontend/src/features/toasts`. Navigation is built from a section registry (`frontend/src/shared/chrome/navDestinations.ts`), with separate phone tabs.
- A new table that refers to a user needs a row in `docs/user-reference-inventory.md`. HEL-562 (account deletion) must then cover it.
