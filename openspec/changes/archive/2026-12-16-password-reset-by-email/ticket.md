# HEL-1716: Password reset by email ("Forgot password?") for password accounts

## Description

A password user who forgets their password can't get back into their account: no "Forgot password?" link, no reset endpoint.
Outbound email works in prod (HEL-1712, HEL-1131).

1. Request: a "Forgot password?" link on the sign-in page leads to a form that takes an email address. The response is
   identical whether or not an account exists.
2. Email: a password account gets a single-use reset link that expires, from `noreply@helioapp.dev`. A Google-only account
   gets an email telling it to sign in with Google.
3. Reset: the link opens a page to set a new password, same rules as sign-up. Using it spends the token.
4. Sign out everywhere: a reset ends every session of that user.
5. MFA: a reset never turns off or bypasses TOTP. A user with MFA still needs their code at the next sign-in.
6. Notice: after a reset, a "your password was changed" email is sent.

## Acceptance criteria

- AC1 An existing password user receives a reset email, sets a new password, signs in with it and not with the old one.
- AC2 The response for an unknown address can't be told apart from a known one, by status, body, headers or time.
- AC3 An expired, used or tampered link is refused with a clear message and an option to request a new one.
- AC4 After a reset the user's other sessions are signed out, proven by a test with two sessions.
- AC5 A user with MFA still needs a TOTP code after a reset.
- AC6 Tokens are stored hashed and no token appears in logs.
- AC7 (owner ruling 2026-12-16) In the same transaction a reset revokes every personal access token and MCP connection of the
  account; each is refused right after it, an unused authorization code cannot become a live connection, other users are
  untouched, a refused or repeated reset revokes nothing, and a failed revocation rolls the reset back.
- AC8 The reset page says so before the user commits; the success page and the notice mail say it again. The audit row holds
  counts only. Share links keep working.

## Security requirements

- Link lifetime 1 hour, works once (owner ruling). Requesting a reset changes nothing; only using the link does.
- Requests are limited per address (account) and per IP.
- The reset page has `Referrer-Policy: no-referrer`.

## Owner rulings and driver decisions

- Unverified users get no mail except the verification link (HEL-1715 ruling). See design D2.
- Google-only accounts get a "sign in with Google" mail, never a way to add a password.
- Reuse `email_link_tokens` (HEL-1715) and the per-address limiter (HEL-837). No second token store.
- Without email settings the link and form say reset is unavailable.
- A reset also revokes access tokens and MCP connections (AC7, AC8; design D6).
