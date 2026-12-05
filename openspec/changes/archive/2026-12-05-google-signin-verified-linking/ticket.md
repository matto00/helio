# HEL-1856: Google sign-in: require email_verified and define account linking

## Description

Found in the Nov 24 pre-release security review.

### Why

* `GoogleProfile` has no `email_verified` field (`api/protocols/auth/AuthProtocol.scala:46`), and `completeOAuth` trusts `profile.email` (`services/auth/AuthService.scala:210`).
* An unverified Google email can claim an address and match the owner allowlist.
* No linking rule when Google sign-in meets an existing password account: the insert fails with a 500, and a later password sign-up for a Google user gets 409.

## Acceptance criteria

- [ ] Google sign-in is refused with a clear error, and no account is created, when `email_verified` is false.
- [ ] An explicit linking rule exists (for example: link only after the user proves the password or the email is verified). No 500s.
- [ ] Tests cover both cases. Can share work with HEL-1715.

## Premise validation (orchestrator, 2026-12-05)

See `.concertino/runs/HEL-1856/evidence/premise-validation.md`. Summary:

* STALE: HEL-1852 already added `GoogleProfile.emailVerified` (parsed from `email_verified`; only `true` / `"true"` count) and already restricts owner-tier promotion to verified Google emails. The owner-allowlist bullet above is already fixed.
* OPEN: sign-in itself is NOT refused when `emailVerified` is false; an account is created (AC1 open).
* CONFIRMED by code read: Google sign-in for an email that already has a password account inserts a second `users` row, hits the `lower(email)` unique index, and `OAuthRoutes` maps the failure to `500 Internal server error` (AC2 open).
* CONFIRMED: password sign-up for an email held by a Google account answers `409 "email already registered"`.
* The frontend `OAuthCallbackPage` maps every callback failure to `/login?error=oauth_failed` ("Google sign-in failed. Please try again."), so a clear, specific error needs a frontend change.

HEL-1715 (password sign-up email verification) is in Backlog and is NOT taken over by this ticket.

## Owner rulings

Answered 2026-12-05 (escalation.answered in events.jsonl, channel chat):

1. **refuse-no-link.** Google sign-in for an email held by a password account returns 409 with a clear "sign in with your
   password" message. No link, no new row, and the unhandled 23505 / 500 goes away. Prove-password-then-link is NOT in
   scope.
2. **refuse-all.** Every Google sign-in, new or returning, is refused when `email_verified` is absent or not true, or
   when there is no email. The synthetic `google:<sub>@helio.invalid` path goes away. The PR body must say plainly that
   an existing account whose only sign-in is an unverified or synthetic Google identity can no longer sign in.
3. **409-with-google-hint.** A password sign-up for an email held by a Google account still gets a 409, and the message
   tells the user to sign in with Google.

Driver notes: do not query prod or any shared DB to count affected accounts (describe the query in the PR). The
frontend shows a distinct, clear error for each refusal, each pinned by a seam test.

## Acceptance criteria as ruled (what the evaluator and skeptic trace)

- AC1: an unverified, absent-claim, or email-less Google sign-in (new or returning) is refused with a clear coded error.
  No account is created or changed, and no session is issued.
- AC2: a Google sign-in for a password account's email gets 409 `EMAIL_REGISTERED_WITH_PASSWORD`, with no link and no
  500. A password sign-up for a Google account's email gets 409 `EMAIL_REGISTERED_WITH_GOOGLE`.
- AC3: there is one red-first test per case, each failable by mutation, with a live DB row check for "no account
  created". The web client shows a distinct message per refusal, pinned by seam tests against shared fixtures.
