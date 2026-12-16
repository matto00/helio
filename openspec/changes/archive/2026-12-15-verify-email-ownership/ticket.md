# HEL-1715: Verify email ownership on password sign-up, and send a welcome email

## Description

Signing up with a password sends no email, and Helio never checks that the person owns the address. `AuthService.register`
validates the request, rejects a duplicate address, then creates the user. The users table has no verified-email field.
The only code that sends email is the beta-access request (`BetaAccessService`). Beta-access requests can come from fake
addresses, and a typo locks the user out of anything sent by email later.

Scope: a single-use, expiring verification link after password sign-up; a welcome email once verified, with a link into
the app; Google accounts count as verified and get no verification email; existing accounts handled as ruled below; the
link can be requested again, rate-limited with the beta-access cooldown idea.

## Owner rulings (2026-12-15, binding, also a comment on the ticket)

1. Unverified users can use the app right away, with a banner asking them to verify. Until verified they cannot request
   or redeem beta access, and they get no mail except the verification link.
2. Existing password accounts start unverified and see the same banner with a button to send the link. They keep any tier
   they already have, nobody is locked out, and no bulk email is sent.
3. The link lasts 24 hours, is single-use, and can be requested again.
4. Owner tier stays Google only (HEL-1852). A password account never gets owner tier, verified or not. This replaces the
   ticket's scope item 3 and its acceptance line.

## Acceptance Criteria

- AC1 A new password user gets a verification email from the configured sender, and the link verifies the address once.
- AC2 An expired or reused link is refused with a clear message and an option to resend.
- AC3 A test proves an allowlisted password account is not owner before or after verification.
- AC4 A verified user gets one welcome email.
- AC5 No token appears in logs, and stored tokens are hashed, like PATs.
- AC6 Unverified: app usable with a banner; beta request and beta redeem refused; no other mail.
- AC7 Existing password accounts start unverified, keep their tier, are not locked out, and get no bulk email; Google
  accounts count as verified.
- AC8 Resend is rate-limited; no response reveals whether an address has an account beyond what register reveals; no
  path here lets anyone change or verify a different account's address.

## Brief constraints

- The token mechanism is reusable for HEL-1716 (password reset, 1 hour lifetime) through a purpose; a token of one purpose
  is never accepted for another. The reset itself is NOT built here.
- The link is not consumed by a GET: the state change is a POST from the page. The page sends `Referrer-Policy: no-referrer`.
- Email unconfigured: sign-up still succeeds and the banner says so honestly. No test or lane sends a real email.
- Links are built from a configured public frontend origin, never the request's Host header.
- New table: FORCE RLS, proven with a NOBYPASSRLS session. JSON schemas, openspec and a client/server seam fixture.
- Banner, resend, verified, expired and already-used states checked at 390 and 1280 px in light and dark.
