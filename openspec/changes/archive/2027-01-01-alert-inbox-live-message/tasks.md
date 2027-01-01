## 1. Backend

- [x] 1.1 V181 `alert_inbox_entries` (D1): table, two partial indexes, RLS enable/force/policy, grant, rollback note
- [x] 1.2 `FiringOutcome`, per-rule advisory lock and `lock_timeout` in `AlertEventRepository` (D2); update its callers
- [x] 1.3 `AlertInboxRepository` with the in-transaction record action, status, list, announce, read, read-all, dismiss (D3, D5, D6)
- [x] 1.4 `services/alerts/delivery`: notification, channel trait, dispatcher (D4); `AlertEvaluationService` reports once
- [x] 1.5 `AlertInboxService`, protocol, routes, `AlertRouteGroup`; wiring without growing any file past 400 lines
- [x] 1.6 JSON schemas in `schemas/alerts`; the endpoints in the helio-api-contract skill
- [x] 1.7 Registrations for the table: user-reference inventory, RLS guard, non-superuser migration spec, teardown self-test

## 2. Frontend

- [x] 2.1 `features/alerts` types, service, slice with session reset, README if the sibling features have one
- [x] 2.2 `services/runFinished.ts` and its two feeds; `useAlertInboxMonitor` (D6, D7) from `useAppShellLifecycle`
- [x] 2.3 `UnreadCount`, the rail's Alerts item, the Me tab's count and menu row, registry entry, route, and the CSP route pattern with its fixture; the Me menu rows in `e2e/support/hel1583-glass-nav/menus.ts`
- [x] 2.4 The Alerts page with its states, actions, paging and focus handling (D8)
- [x] 2.5 The message: one toast per claim
- [x] 2.6 DESIGN.md: §9 rail order and the count's colour, §12 the Me tab and its menu

## 3. Tests (red first, each saved)

- [x] 3.1 Entry is certain: the dispatcher dies and the alert is in the inbox; a failing entry stores no event, then retries
- [x] 3.2 Two concurrent evaluations leave one active event and one new firing; re-fire leaves read state; ended snooze
- [x] 3.3 A held rule lock ends as a logged failure in bounded time with the run unaffected
- [x] 3.4 Dispatcher: hanging, throwing and failing channels do not delay or fail the evaluation; 3 attempts; isolation
- [x] 3.5 RLS as a non-superuser role: read, update, delete, insert as another user; an unreadable Output is absent; migration creates no entries
- [x] 3.6 Routes: count, read, read-all bound, dismiss, paging, 404 for another user's id, 400s, two concurrent announces
- [x] 3.7 The unread status uses its partial index (query plan on a filled table)
- [x] 3.8 Seam test: shared JSON fixtures read by the backend protocol test and the frontend service test
- [x] 3.9 Jest: monitor (poll, hidden, nudge limit, reload, sign-out, sign-in on a reloaded page, 429, 401, malformed answer), page states and focus, rail and Me tab, toast
- [x] 3.10 `e2e/support/backgroundReads.ts` used by the no-request recorders, hel1578's path list and the request counter, with its jest or spec test
- [x] 3.11 Look at the running app in both themes at 1280 and 390 px; save the screenshots outside the repo
