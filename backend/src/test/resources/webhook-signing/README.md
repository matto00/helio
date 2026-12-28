# Signed webhook fixtures (HEL-2271)

All pages were read on 2026-12-26. No secret here is real, and GitHub and Stripe are never called.

- `stripe-event.body`: the Event object of <https://docs.stripe.com/api/events/object>. Its `client_secret` value is
  replaced with a placeholder, so no scanner takes it for a credential. These exact bytes are signed.
- `stripe-event.openssl.txt`: Stripe publishes no signature test vector, so this was made by `openssl`, not by our code:
  `{ printf '%s.' 1686089970; cat stripe-event.body; } | openssl dgst -sha256 -hmac <made-up secret> -r`
  with the made-up secret the scheme spec joins from parts.
- `github-example-delivery.json`: the "Example webhook delivery" body of
  <https://docs.github.com/en/webhooks/webhook-events-and-payloads>, with the elided (`...`) lines removed.
- `github-issue-full.json`: an `issues` delivery built from the full example of "Get an issue" on
  <https://docs.github.com/en/rest/issues/issues>, for a realistic column count.
- `github-push-commits.json`: `commits` from the example of "List commits" on
  <https://docs.github.com/en/rest/commits/commits>, for the `commits` row path. Its email addresses are replaced with a
  placeholder domain (the repo's scanner refuses others).
