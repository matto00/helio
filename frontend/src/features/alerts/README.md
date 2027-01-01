# Alerts

The in-app alert inbox (HEL-517): `types/`, `services/alertsService.ts` (`/api/alert-inbox`), `state/alertInboxSlice.ts`
(unread count and the page's list), `hooks/useAlertInboxMonitor.ts` (the 30 s check and the one-time message, mounted by
`useAppShellLifecycle`) and `ui/` (the `/alerts` page and the unread count pill the rail and phone tabs show).
`state/lastAlertStatus.ts` keeps the last check in `localStorage`, so a page opened within 30 s of it shows that count
and does not read again: opening pages quickly must not use up the user's request limit (HEL-2348).

**Does not belong here:** alert rules and their evaluation (backend), or delivery by email and push.
