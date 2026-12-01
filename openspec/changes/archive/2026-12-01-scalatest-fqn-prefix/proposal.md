## Why

CONTRIBUTING.md forbids inline fully qualified names, and `npm run check:scala-quality` (pre-commit hook and CI) enforces it from a prefix list. That list has no `org.scalatest.`, so an inline `org.scalatest.BeforeAndAfterEach` in a spec passes the hook today; one such name already landed on main (`InsightRenderServiceSpec.scala:34`).

## What Changes

- Add `org.scalatest.` to `FQN_PREFIXES` in `scripts/check-scala-quality.mjs` (the only copy the hook and CI run).
- Add a red selftest case for `org.scalatest.` and a green case proving an `import org.scalatest...` line stays exempt, in `scripts/check-scala-quality.selftest.mjs`.
- Replace the one existing inline name (`InsightRenderServiceSpec.scala:34`) with a top-of-file import.
- Leave `backend/scripts/check-scala-quality.mjs` untouched: it is a stale pre-HEL-1386 fork that nothing invokes (no hook, CI, or package.json reference; there is no `backend/package.json`). Its removal is a candidate follow-up, not this change's scope.

## Capabilities

### New Capabilities

### Modified Capabilities
- `scala-inline-fqn-guard`: the guard additionally covers the `org.scalatest.` namespace.

## Impact

- `scripts/check-scala-quality.mjs`, `scripts/check-scala-quality.selftest.mjs`, one test spec file. No production code, schema, migration or API change.
