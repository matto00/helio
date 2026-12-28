# Notes for the PR text (HEL-2298)

- Times before and after, with the deliberate fault for each: `timings.md`.
- Removed classes and what each covered: `removed-classes.md`. Approvals: `../removal-approvals.md`.

## Known gaps

- Amending a code commit with only a report skips the hook's code checks: git doesn't tell the hook about an amend. The
  same holds for a report commit on top of a `git commit -n`. CI still runs everything.
- The new `ci.yml` steps had not run on CI when this was written.
- On a `main` run the backend legs start about 45 s later, because the sbt self-test now runs in `backend-compile`.
- The CI saving is an estimate until a CI run is measured.
- `RestRowShapeCornersSpec` turns red only for a gross slowdown. Its 10 s bound is the same as before.

## Where the sbt hang self-test runs

| CI run | Self-test |
| --- | --- |
| PR that changes a covered file | runs |
| PR that changes none | skipped, with the reason in the log |
| PR whose file list is unreadable or empty | runs |
| Full `main` run | runs |
| `main` run that reuses a PR result | runs |

## Not archived yet

The change folder is archived after the batch's final review. The change adds or changes requirements in four specs:
`precommit-ci-parity-guard`, `backend-ci-test-execution`, `agent-surface-credential-gate`, `dev-data-teardown`.
