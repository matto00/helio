# HEL-2256: SQL driver errors become an ordinary connection failure (first of two parts)

## Description

First, separately delivered part of HEL-2256. Some failures of a database driver are not handled as a failed connection today. This part makes every driver error an ordinary
connection failure. The connection deadline itself is the second part and is not in this change.

## Acceptance Criteria

- AC1: any driver error, from either SQL driver, on connect, read, cancel, rollback or close, becomes an ordinary failure with the
  existing curated error, through the connection test, inference, preview, refresh and pipeline runs.
- AC2: after such a failure the thread, the socket and the rows-pool claim are released, and the connection is not reused.
- AC3: real JVM failures (memory, stack) are not caught.
- AC4: every login method that works today keeps working.
- AC5: the egress guard is unchanged.
- AC6: red first, and shown against a running backend.
