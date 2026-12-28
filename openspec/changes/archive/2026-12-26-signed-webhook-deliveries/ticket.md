# HEL-2271: Accept webhook deliveries from services that sign requests (HMAC) instead of sending a token

## Description

HEL-604 added a webhook source whose sender must put a secret token in the `Authorization` header. Many popular services
can't do that. They sign the body with a shared secret (HMAC) and send the signature in a header of their own. So a user
can't point GitHub or Stripe straight at a Helio webhook source.

To decide in the design:
- Which services to support first, and whether a general "header name + algorithm" setting covers most of them.
- How the secret is stored. A token is stored only as a hash, but an HMAC secret must be readable by the server, so it
  needs the encrypted credential store.
- How replays are refused (timestamp checks where the service signs one).
- The answer to setup handshakes, such as Slack's URL verification.
- The signature must be checked over the raw body, within the same size and rate limits, and a wrong one gets the same
  401 as a wrong token.

## Owner decision (2026-12-25)

Support GitHub and Stripe before launch, built so that more services can be added later. Shopify, Slack, Linear and
Typeform come after launch.

## Acceptance Criteria

1. A user can connect GitHub, and Stripe, to a webhook source without a service in between, tested with signed example
   bodies from their docs.
2. The signature is checked over the exact raw body, in constant time, within the size and rate limits; a wrong one gets
   the same 401 as a wrong token, and nothing before a verified signature tells a caller whether a source exists.
3. The signing secret is stored encrypted and is never shown again, logged or put in an error or audit row.
4. Stripe deliveries with an old timestamp are refused; what a replay can do for each service is stated.
5. GitHub's `ping` is answered with success and changes no rows.
6. The source page gives the setup steps for each service, the secret controls and the last delivery's result, in both
   themes at 1280 and 390 px, and says that `replace` mode keeps only the newest delivery.
7. Token webhooks work exactly as before; the `webhookSource` flag stays off for every tier.
8. Adding another signing service later needs one new scheme entry, not changes to the ingest path.

## Scope notes

Migration V173 is reserved. HEL-606 (append mode, V172) is unmerged and touches the same files; do not edit its branch.
