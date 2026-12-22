# HEL-2213: REST source form says no connector exists when the list failed to load

## Description

If the connector list fails to load while someone is adding a REST source, the picker says that no connector exists
yet and offers to create one. That is false, and it can lead people to create a duplicate connector.

HEL-514 fixes this for the Google Sheets form only, as an opt-in on the shared picker (`ConnectorSelectField`). Make
that the behaviour for every form and remove the opt-in. Start after HEL-514 merges (it merged as 44cef5165).

origin_kind: followup
origin_ticket: HEL-514

## Acceptance criteria (Done when)

- A failed load shows the failure, with a Retry that loads the list again without losing what is in the form.
- "No connector yet" appears only when the list loaded and is empty.
- Every other form that uses the shared picker behaves the same way.
- HEL-514's Sheets-only opt-in (`retryOnFailure`) is removed.

## Labels / priority

Bug, Follow-up. Medium. Project: Helio — Platform Readiness.
