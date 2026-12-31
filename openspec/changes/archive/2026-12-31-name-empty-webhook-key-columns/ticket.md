# HEL-2320: Webhook row key: a mistyped column among several can replace unrelated rows

## Description

When one of a webhook source's key columns has never had a value, the page names that column, and rows are added instead of replaced until it has one.

**Why:** `read from code` in HEL-609, which behaves as its spec says. A webhook source can recognise a row by several key columns together, for example shop and order number. If one of the names is mistyped, rows are compared by the others only. With "Keep the newest row", order 17 of one shop then replaces order 17 of another, and the replaced row is gone. The page counts replaced rows, but it warns only when no stored row has a value in any key column. This must be fixed before `webhookSource` is turned on for users.

## Done when

- When a key column has no value in any stored row or in a new delivery, the page names that column. The API gives the same information. (fails today)
- While a key column has never had a value, rows are added, not replaced, with "Keep the newest row". (fails today)
- Once every key column has had a value, rows are replaced as today.

## Must not

- Change a column that is only sometimes empty: it keeps working as today.

## Decide

none

## Surfaces

untrusted input, data deletion

## Owner's answer (form, 2026-12-30, relayed by the driver on the ticket)

To "If one of those columns has never had a value (probably a typo), should rows still be replaced?": "No, add them (Recommended)". The owner was told that nothing gets lost this way, but repeated rows can pile up until the typo is fixed.

## Scope notes (2026-12-31, owner's form, relayed by the driver)

- "Keep the first row", asked whether Helio should add every row until each key column has had a value, as "Keep the newest row" does: "Yes, add every row (Recommended)". It joins this ticket.
- The page texts: "Approve them (Recommended)", with the wording for "Keep the first row" matched to that answer.
- HEL-2337's fourth webhook test case ("5,000 chunked bytes") may accept a closed connection too: "Yes, accept it (Recommended)". A test-only commit of its own in this PR.

origin_kind: followup, origin_ticket: HEL-609. Labels: Follow-up, Bug. Related: HEL-2315 (large writes per delivery, next), HEL-2327.
