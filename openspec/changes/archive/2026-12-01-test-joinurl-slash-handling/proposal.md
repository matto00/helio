## Why

`joinUrl` (`RestRequestComposer`, extracted by HEL-1903) builds every REST source request URL from `baseUrl` and
`endpoint`, yet no test calls it. HEL-1903's evaluation showed dropping `.stripPrefix("/")` survives all REST specs, so a
regression would silently send requests to `base//path`.

## What Changes

- Add one new ScalaTest spec, `RestRequestComposerJoinUrlSpec`, pinning `joinUrl`'s output for the 2x2 matrix of base
  with/without a trailing `/` and endpoint with/without a leading `/`, plus an empty endpoint (with and without a
  trailing `/` on the base), and the public `RestApiConnectorDriver.joinUrl` delegate.
- Record (never commit) source mutations of `joinUrl` and commit their red runs as `.txt` evidence.
- No production code changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. `skip_specs: true`: this change adds tests for existing behaviour; no requirement changes.

## Impact

- `backend/src/test/scala/com/helio/domain/connectors/RestRequestComposerJoinUrlSpec.scala` (new).
- Evidence `.txt` files under this change directory.

## Non-goals

- Changing `joinUrl` behaviour, including edge cases such as an endpoint with two leading slashes (escalate instead).
- Editing existing REST specs (avoids conflict with in-flight HEL-1901).
