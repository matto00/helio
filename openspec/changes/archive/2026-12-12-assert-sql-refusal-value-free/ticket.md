# HEL-2090: SQL refusal test should assert the database and user are absent from the message

## Description

HEL-2007's SQL refusal test checks that the refinement gate refuses, but not that the refusal message leaves out the SQL
source's database name and user. The message is meant to be value-free.

Found during HEL-2007; filed by owner triage on 2026-12-11. Project: Helio — Platform Readiness. Label: Follow-up.
Related: HEL-2007, HEL-2088.

## Acceptance Criteria

- The test asserts that the database name and user are absent from the SQL refusal message.
- A mutation that adds either one to the message turns the test red.

## Driver brief (claims to verify, not facts)

- HEL-2088 (33f81cc92) routes SQL host resolution through the injected resolver seam; use the seam, no real DNS.
- Cover every place the same refusal message is produced (preview, apply, any route that reuses it). Assert the
  database name and user, and the host and password too if they could appear. Use distinctive fixture values.
- Red first = a mutation adding the database name or user to the message turns the test red. If the message already
  leaks either one, that is a finding: fix it in this PR.
