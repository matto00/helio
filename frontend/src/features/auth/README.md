# Auth

Authentication: login/register/MFA/OAuth pages (`ui/`), session state
(`state/authSlice.ts`), the API client (`services/authService.ts`), user
types (`types/user.ts`), and post-login redirect handling
(`utils/postLoginReturnTo.ts`).

`emailVerification/` (HEL-1715) holds proof of email ownership: the shell banner, the `/verify-email` page (public,
POSTs only on a button press), the send/confirm service, and `refreshCurrentUser` (kept out of `authSlice.ts`).

`passwordReset/` (HEL-1716) holds password reset: `/forgot-password` (asks for a link; its confirmation never claims an
account exists or mail arrived), `/reset-password` (public, sends nothing until submit, re-checks the session after
success), the three-call service and the availability hook the sign-in page reads. Both pages sit outside
`PublicOnlyRoute`; `/reset-password` is a no-referrer page (one entry in `src/hosting/tokenPages.json`, a `firebase.json` block, `useNoReferrer`). A reset also
deletes every access token and MCP connection of the account, and every webhook ingest token (HEL-604), so the page says so before the submit and again after it.

**Belongs here:** sign-in/sign-up flows, session state, and route guards
(`ProtectedRoute`, `PublicOnlyRoute`).
**Does not belong here:** account settings/API tokens/MFA management once a
user is signed in, which live in `settings`.
