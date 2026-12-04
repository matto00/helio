# HEL-1976: Wave 4e: split backend test files over 400 lines in api (root, http, protocols, routes auth/dashboards/mcp/panels/patchsets)

## Description

Sub-wave 4e of HEL-1948 (wave 4 of the file-length cleanup backlog). Owner ruling 2026-12-03: six sub-waves by
package, one PR each.

Split every tracked Scala file over the CONTRIBUTING.md ~400-line limit under `backend/src/test` in the
`com.helio.api` root package, `api/http`, `api/protocols` (and its subpackages) and the `api/routes` packages `auth`,
`dashboards`, `mcp`, `panels` and `patchsets` (14 files, 11,597 lines at a6aaa3a54; re-measured identical at the base
eb0f0225e, and no other spec in these packages is over 400 lines), with no behaviour change. HEL-1948's acceptance
criteria apply. Reuse the method sub-waves 4c (HEL-1974, PR #1360) and 4d (HEL-1975, PR #1361) confirmed; 4d passed
every gate on its first round.

The branch, commits and PR name HEL-1976 only. The parent file-length cleanup epic's ticket id is never written
anywhere in this change, the PR, the branch, commits or Linear comments: Linear closes a referenced issue on merge,
and closing that epic cascade-closes every open wave. No Linear issue other than HEL-1976 is changed by this run.

## Acceptance criteria (HEL-1948's, applied to the 4e files)

- Re-measure at start. Record the before and after line counts in the PR. Report any spec in these packages now over
  the limit that the sub-wave proposal did not list (none at eb0f0225e).
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  sorted multiset of full test names (and name+outcome) before and after from `sbt testFull` (run in exact-partition
  shards), plus the CI JUnit artifacts of a base run and the PR run.
- `backend/project/test-suite-weights.tsv` (HEL-1926) updated for the new suite names with times from the PR's own CI
  run plus max(1.0 s, measured per-class setup), so CI's backend shards stay balanced under the 660 s ci-sbt deadline
  (560 s acceptance signal). Record the shard timings from the PR's CI, and note the effect on HEL-1936. A leg over
  560 s is reported with its numbers and raised at the final gate; shards are not re-partitioned by hand.
- Shared fixtures move into helpers rather than being copied. The Scala quality check, the scalatest-name guard and
  `check:test-temp-dir-hygiene` stay green.
- Each suite's DB lifecycle stays per class: a split class that needs a migrated state sets it up itself or through a
  shared helper, never by relying on suite order.
- Name-pinned references to moved specs are updated in the same PR (never a Flyway migration file).
- Every resulting file is at or under ~400 lines. CI green.
- Test titles stay byte-identical (the lane C11 flake list matches on title).
- PR title "HEL-1976 Split backend test files over 400 lines (wave 4e)"; body says "Closes HEL-1976" and
  "Part of HEL-1948", and names no other ticket of the cleanup epic.
- HEL-1948's "fold in any open split ticket" AC: this run changes no Linear issue other than HEL-1976 (driver rule);
  any such ticket found is reported, not closed.

## File list (4e, at eb0f0225e, `backend/src/test/scala/com/helio/api/`)

- `protocols/sources/DataSourceProtocolSpec.scala` 410
- `routes/mcp/McpRefreshFamilyRoutesSpec.scala` 417
- `routes/patchsets/PatchSetStaleCheckRoutesSpec.scala` 420
- `routes/auth/MfaApiRoutesSpec.scala` 422
- `protocols/assistant/AssistantProposalToolSchemasSpec.scala` 428
- `protocols/pipelines/PipelineStepConfigCodecSpec.scala` 485
- `ApiTokenAuthSpec.scala` 572
- `http/ExistenceNotLeakedRoutesSpec.scala` 583
- `routes/dashboards/DashboardPanelAclSpec.scala` 658
- `routes/dashboards/PublicDashboardRoutesSpec.scala` 678
- `routes/auth/GoogleOAuthRoutesSpec.scala` 735
- `routes/panels/FormSubmitRoutesSpec.scala` 818
- `AuditMutationInstrumentationSpec.scala` 1,229
- `ApiRoutesSpec.scala` 3,742
