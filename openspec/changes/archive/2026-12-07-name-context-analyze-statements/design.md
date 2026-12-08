## Context

See proposal.md - Why. Current state, verified on 04f308631:

- `PipelineContextAnalyzeQueryCountSpec` (101 lines) extends `ContextAnalyzeApiFixture` (on `TwoUserRlsApiFixture`)
  and overrides `wrapPool(role, ds)` to wrap the `helio_app_test` pool and the `helio_privileged` pool with the
  count-only `CountingDataSource.wrap(ds, counter)`. Its first test seeds 10 then 200 same-shaped pipelines
  (root -> join on a secondary source -> filter -> upsertsource to a dataset), measures ONE
  `GET /api/pipelines/context-analyze` request after a warm-up, and asserts `large shouldBe small` and
  `(large._1 + large._2) should be <= 16`.
- The request goes through the real route tree as a signed-in user, so session authentication statements (and any
  RLS `set_config` per transaction) are counted along with the route's own reads.
- HEL-2003 (6cca881e4) added `StatementLog`, the recording overload `CountingDataSource.wrap(ds, counter, log, pool)`,
  `Observed(pool, sql)` and `StatementLabel.of` / `StatementLabel.problems(observed, expected, exact)` (multiset diff
  naming each unexpected statement with its SQL prefix and, when `exact`, each missing one), and used them in
  `OutputHistoryQueryCountSpec` (expected `Vector[String]` per route, one comment per entry, `Bound = list.size`,
  `assertStatements` helper printing the observed labels).
- `DashboardListStatementCountSpec` also overrides `wrapPool` with the count-only overload; it is not touched.

## Goals / Non-Goals

**Goals:** the context-analyze cap is the length of a named statement list derived from executed SQL; an extra or
vanished statement fails the spec naming it; `large shouldBe small` unchanged.

**Non-Goals:** production code changes; `ProvenanceServiceSpec`; `DashboardListStatementCountSpec`; the second test in
this spec ("omit a pipeline whose analysis fails...") stays byte-identical.

## Decisions

**D1. Reuse HEL-2003's tools unchanged.** Add a `StatementLog` field and switch `wrapPool` to the recording overload
with pool names `"app"` / `"priv"` (same naming as `OutputHistoryQueryCountSpec`). Counters stay, so the
`(app, priv)` tuple and `large shouldBe small` are computed exactly as today. `measure()` additionally clears the log
at the same point it resets the counters and snapshots it after the measured request. No change to
`CountingDataSource`, `StatementLabel` or `StatementLog` is planned.

**D2. Expected list from observation, then verified against code.** The executor first runs the spec with the
observed labels and SQL prefixes printed (at 10 and at 200 pipelines), saves that output as evidence, and then maps
every observed statement to the code that issues it (repository method / service / directive), reading the code, not
guessing from the label. Only then is `ContextAnalyzeStatements` written: a `Vector[String]` of `pool:label` entries
with one trailing comment per entry naming that code. If two different statements collapse to one label, both entries
are listed (multiset) with distinct comments; the label function is changed only if a collapse would hide a real
distinction that matters to the cap, and then with a `StatementLabelSpec` case added for it (reported in the PR).

**D3. Exact match on both measurements.** The seeded path is deterministic (same shape, same user, same request), so
the observed statements at 10 AND at 200 pipelines must each EQUAL the expected multiset
(`StatementLabel.problems(..., exact = true)`). No sub-multiset check is needed here: this route has no branch that
legitimately skips a statement for this seed. `ContextAnalyzeBound = ContextAnalyzeStatements.size` and
`(large._1 + large._2) should be <= ContextAnalyzeBound` replaces `<= 16`; the test name keeps its meaning. If the
observed label multisets at 10 and 200 differ (even with equal counts), that is a finding: stop and report it (it
would mean the statement set depends on pipeline count), never widen the list to cover both.

**D4. `large shouldBe small` stays verbatim**, and stays before the named-list assertions, as today.

**D5. Proof (red before the change is trusted).**
(a) Red-first: the spec with the expected list written but before the recording wrap is wired (or with a deliberately
empty expected list) fails naming every observed statement; the run is committed as `.txt` evidence.
(b) Mutation 1 (unnamed statement): temporarily add one extra read to the context-analyze request path in production
code (e.g. an extra trivial query in the route's service read), run the spec, and record that it fails with
`unexpected statement <label> (SQL: ...)`. Revert; never commit.
(c) Mutation 2 (expected statement stops running): temporarily stop one expected statement from running in the
production path (e.g. skip one batched read and substitute an empty result), run the spec, and record that it fails
naming `missing expected statement <label>`. Revert; never commit. Removing an entry from the expected list instead
does not satisfy this AC (that names it unexpected, not missing).
Both mutation runs are saved as evidence under `.concertino/runs/HEL-2017/evidence/` and the diff is confirmed clean
afterwards (`git status`/`git diff` on the touched production file).

**D6. Regression.** Run `PipelineContextAnalyzeQueryCountSpec`, `DashboardListStatementCountSpec`,
`OutputHistoryQueryCountSpec` and `StatementLabelSpec` in full; all green.

## Risks / Trade-offs

- [Session/auth statements are part of the list] -> intended: they run on every request and a new one should be named;
  each gets a comment naming the auth code that issues it.
- [Warm-up caching] -> `measure()` already measures the second request; the log is cleared at the same point.
- [Lane DB] -> the spec builds its own pools from the test config; it must run against the lane-private DB
  (`helio_hel2017`), never the shared dev DB.

## Planner Notes

- Self-approved: test-only, archive with `--skip-specs`; no production code committed.
- Files expected: `PipelineContextAnalyzeQueryCountSpec.scala` only (stays well under 400 lines).
