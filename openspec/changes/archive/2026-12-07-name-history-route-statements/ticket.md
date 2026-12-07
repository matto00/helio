# HEL-2003: Make OutputHistoryQueryCountSpec's public-route statement cap derived or self-explaining

## Description

Found while delivering HEL-1863 (triaged standalone by the owner).

`OutputHistoryQueryCountSpec` caps the number of statements the public panel history route runs with a hand-set
number. HEL-1863 added one standing statement to every public panel route and raised the cap from 9 to 10. The spec's
real purpose is to prove the count does not depend on history size, but a bare number lets any extra read be "fixed"
by bumping it, with nothing saying what each statement is.

## Acceptance criteria

- [ ] The cap is derived from, or annotated with, the named statements the route is expected to run (for example a
  list of expected statement labels whose length is the cap), so raising it requires naming the new statement.
- [ ] The independence-from-history-size assertion (few vs many points) is unchanged.
- [ ] A mutation that adds an unnamed statement to the route turns the spec red with a message that says which
  statement is unexpected.

## Driver notes (claims to verify)

- Test-only unless the probe shows otherwise.
- HEL-2002 (378def496) added `DashboardListStatementCountSpec`, which reuses `CountingDataSource`; reuse one
  counting/labelling helper rather than a second mechanism, and do not change that spec's guarantees.
- Labels come from something real (the SQL text's statement kind and leading table, or a stable tag), never a list
  that is merely as long as the old number.
- List every other hand-set statement cap in the backend tests; convert only if trivially the same helper, otherwise
  list for follow-up triage.
- Avoid the files HEL-2011 (assistant) and HEL-2000 (SQL driver/pool) are editing.
