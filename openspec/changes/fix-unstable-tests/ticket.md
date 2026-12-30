# HEL-2326: Fix the tests that fail CI now and then: eight seen on 28-29 December

## Description

Owner decision, 2026-12-29: fix these before new features. In one night, unstable tests turned main's CI red three times and cost reruns on two PRs. Each one holds up the next merge by about 10 to 25 minutes.

**Failed in CI**

1. `ObjectSourceConfigEditSpec`, for both S3 and GCS: "should be what creating the edited source reads, for one file, a prefix and newest". It compares the order in which parallel reads arrive.
2. `SchemaHoldSpec` line 302: "should stay Chunked, keep the charge until the last chunk, and be byte-identical to the compact printing". The charge read was 0 instead of at least 52,428,800.
3. `WebhookSigningSecretSpec`: "should be encrypted, under the source's name, and appear in no other answer, audit row or log line". It reads a log list while other threads still add to it.
4. `WebhookSigningSecretBodySpec`: "should answer 400 for a declared body cut off ..." (connection reset).
5. `OutboundHeadersNotQuotedSpec`: "the Google sign-in exchange". It reads a late log line of the test before it.
6. Browser test `hel1684-draft-structural`: "+ lane step: Discard restores the saved pipeline with no request". A step preview request was still sent.

**Failed on the desktop only**

7. `SqlTlsPostgresSpec` line 62: "should be refused with SqlTlsRefusedException (host mismatch)". It reads a flag that its fake server sets on another thread.
8. `SqlRowReaderSpec`: "never both succeed and abort ..." (timing under load).

**Done when**

* The cause of each is shown by making it fail on purpose, for example with a planted delay.
* Each is fixed at the cause: no longer timeout alone, no retry, no weaker check.
* Each passes many times in a row under load. The number of runs is written down.
* If one of them turns out to be a real bug in the product, it is reported before anything is changed. Numbers 2 and 6 are the likeliest.

origin_kind: followup
origin_ticket: HEL-2316

---
# Comment 1 (2026-12-29T19:07Z)

Two more tests to include, seen on 2026-12-29 in HEL-2285's local full backend run. Each passed when run alone on the same code:

* `WideRowRunSameHashSpec` R2: processor-time ratio 0.52, allowed 0.50.
* `SqlHostSeamSpec` "rebinding resolver ... (c)": port already in use.

# Comment 2 (by the driver agent, 2026-12-29 evening)

This ticket starts next.

**One more test to include:** `OAuthTokenClientSpec` "log the connector, host and status, and nothing of the request or the reply". It failed on main on 28 December and again on PR #1630 on 29 December. The first time, it also caught a late log line from the test before it.

**Seen again since this was written:** `ObjectSourceConfigEditSpec` (S3 and GCS on PR #1630, GCS on main) and `SchemaHoldSpec` line 302 (on main).

**Not part of this ticket:** `hel1681-refresh-control` "keyboard: Enter on the focused button ...". That is a real product fault, and HEL-2333 fixes it.

## Acceptance Criteria (restated from the ticket and the driver's scope)

- AC1: for each of the eleven tests, the cause is shown by making it fail on purpose, with the raw red output committed.
- AC2: each is fixed at the cause, in test and test-support code only: no longer timeout alone, no retry, no weaker check.
- AC3: each still catches the fault it was written for, shown red on that fault (a mutation, reverted afterwards).
- AC4: each passes many times in a row under load; the number of runs is written down.
- AC5: a real product fault is reported with proof and the product is not changed.
- The eleven: ObjectSourceConfigEditSpec (S3 and GCS), SchemaHoldSpec line 302, WebhookSigningSecretSpec,
  WebhookSigningSecretBodySpec, OutboundHeadersNotQuotedSpec, hel1684-draft-structural Discard, SqlTlsPostgresSpec line 62,
  SqlRowReaderSpec "never both succeed and abort", WideRowRunSameHashSpec R2, SqlHostSeamSpec (c), OAuthTokenClientSpec log line.
