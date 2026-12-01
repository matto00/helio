# HEL-1010: Move the connector completion token off the query string and assert the no-logging property mechanically

## Description

HEL-955 shipped the pending-connector handoff. Its `GET /api/connectors/completion?token=...` lookup -- added during
the cycle-2 review so the completion page could render the correct credential field -- carries the completion token
**in a query string**.

This adds no new exposure today: the completion page URL already carries the token, and nothing in the stack logs
request URIs. The deviation was reviewed, accepted, and the design's claim softened. This ticket is not a bug report.

The problem is that "nothing logs it today" erodes silently. Any of: a referrer-policy change, an access log being
enabled, an APM agent being added, a CDN or reverse proxy in front of the app -- makes the exposure real without
anyone touching this code. Cloud Run's own request logging would capture the full URI.

`design.md` D5 of the HEL-955 change chose **body, not query string**, explicitly because "a query-string credential
lands in access logs and `Referer` headers." Read `openspec/changes/archive/2026-09-06-pending-connector-handoff/design.md`
(D5, and the THREAT bullet in Risks) before changing anything.

## Scope

(a) Move the token off the query string, restoring D5's intent. The shape is a decision: a header, or a POST-shaped
lookup. Whichever is chosen must preserve HEL-955's tested properties:

- every failure mode (unknown / expired / consumed / superseded / never-existed) stays byte-identical in status and
  body -- the endpoint must not become an existence oracle for another owner's pending Connectors;
- no failure path costs an extra query;
- the response still discloses only the narrow auth shape, never credential material, never `defaultHeaders`.

(b) Assert the no-logging property mechanically: a test that fails if a completion token can reach a log sink.

## Acceptance criteria

- [ ] The completion token no longer appears in any request URI reaching the backend.
- [ ] The indistinguishability guarantee is re-verified after the change (expired / consumed / superseded / unknown
      remain byte-identical).
- [ ] A mechanical check fails if a completion token becomes loggable -- verified by mutation (the check goes red when
      the property is broken, not merely passes today).
- [ ] `design.md` D5's mitigation wording is restored to its stronger form once the code again supports it.

## Driver instructions (this run)

- Shape choice is the planner's, unless it changes a contract consumed outside the web client (helio-mcp, public API
  docs) in a way the ticket does not anticipate -- then escalate.
- (b) must fail if a completion token can reach a log sink OR a request URI, proven by mutation.
- Restore D5's stronger wording in the LIVING spec (not the archive). Keep schemas/, CLAUDE.md endpoint text and the
  client in step; seam test if the client request shape changes. Visual check of the completion page in the running
  app, both themes, if its UI changes at all.
- No migration expected (next free V151). Avoid HEL-1896 files (scripts/check-scala-quality.mjs, inline
  org.scalatest fixes) and HEL-1903 files (RestApiConnectorDriver split).

## Context

Spun out of HEL-955 (PR #588, `9b154596`). Related: HEL-828, HEL-590, HEL-1861 (v0.12, broader capability-token
redaction; not in scope here).
