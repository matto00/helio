# HEL-1902: RestPaginatedRunSpec api_key re-application test cannot fail

## Description

origin_kind: followup
origin_ticket: HEL-1013

The `RestPaginatedRunSpec` test meant to prove that the api_key is re-applied on every page request cannot fail. Its
stub echoes the key into its own `Link` header, so the next-page URL already carries the key even when the driver never
re-applies it. The HEL-1013 PR states that this test is not evidence.

## Acceptance criteria

* The stub no longer puts the key into `Link`.
* The test asserts exactly one `key=sekret` on every request.
* A mutation that stops re-applying the key turns the test red.

Test-only change.

## Driver brief additions (2026-12-01)

* Record the mutation run; never commit the mutation.
* Check the cursor / next_url / page / offset paths for the same echo pattern and state in the PR whether each is
  covered.
* If the fixed test exposes a real defect (key not re-applied on some style), stop and escalate (scope).
* No production code change, no migration. Do not refactor `RestApiConnectorDriver.scala` (HEL-1903 owns that split).
