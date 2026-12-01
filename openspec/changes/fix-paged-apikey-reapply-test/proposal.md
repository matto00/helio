## Why

`RestPaginatedRunSpec`'s "re-apply the api_key query parameter on every followed page" test cannot fail: its stub copies
the request's `key` into the `Link` next URL, so every followed page carries `key=sekret` even if the REST driver never
re-applies the credential (HEL-1013 follow-up). A test that cannot fail is not evidence for the credential path.

## What Changes

- The `/big` stub in `RestPaginatedRunSpec` emits a `Link` next URL with no `key` parameter.
- The test asserts that every logged request carries exactly one `key` query parameter, equal to `sekret`, and that the
  stub's own next URLs carried none (so the key on pages 2+ can only come from the driver).
- A `next_url`-style stub route and test with the same shape (server-supplied next URL without the key), because
  `next_url` is the only other style whose next URI is server-supplied and so has the same echo exposure.
- Red evidence: the new tests run against a temporary mutation that disables the driver's per-page key re-application
  (red), and the old test under the same mutation (green, proving the original defect). The mutation is never committed.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. No behavior changes (`skip_specs: true`); `rest-source-pagination` already requires the credential on every page.

## Impact

- `backend/src/test/scala/com/helio/services/pipelines/RestPaginatedRunSpec.scala` only.
- No production code, schema, migration or frontend change.

## Non-goals

- Refactoring `RestApiConnectorDriver.scala` (HEL-1903).
- New api_key tests for `cursor` / `page` / `offset`: their next URIs are built from the first request's URI, which
  already carries the key, so a re-application mutation cannot be observed there. The PR states this per style.
