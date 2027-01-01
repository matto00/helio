# Alerts

The in-app alert inbox (HEL-517): `types/`, `services/alertsService.ts` (`/api/alert-inbox`), `state/alertInboxSlice.ts`
(unread count and the page's list), `hooks/useAlertInboxMonitor.ts` (the 30 s check and the one-time message, mounted by
`useAppShellLifecycle`) and `ui/` (the `/alerts` page and the unread count pill the rail and phone tabs show).

**Does not belong here:** alert rules and their evaluation (backend), or delivery by email and push.
