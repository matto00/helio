# HEL-2302: Jest: stop repeating the type check that CI already runs

## Description

Owner approved, 2026-12-27, after the test audit (HEL-2297). Jest checks types while it compiles, and separate CI steps
check them again. Turning it off in Jest could save about 100 s per CI run (estimate), and time in every local commit.

## Acceptance criteria

- Every file that Jest compiles is covered by one of the separate type checks, test files included, in CI and in the
  commit hook. A type error planted in each kind of file proves it.
- The saving is measured, with and without a warm cache.
- No test changes its result.

origin_kind: followup
origin_ticket: HEL-2297
