## Context

All eleven were read against the code at ed2e672f4; round 1 of the design review probed several (skeptic-design-1.md). Every
cause is still made to fail on purpose before its edit (tasks group 1). `RootLogCapture` is used by 19 specs.

## Goals / Non-Goals

Goals: remove each cause; keep or tighten every check. Non-goals: product edits, longer timeouts, retries.

## Decisions

Each entry: cause, whose fault, fix, and the product fault the test must still catch (shown red by a reverted mutation).

**D1 ObjectSourceConfigEditSpec (S3, GCS).** `contentKeys` lists content requests in ARRIVAL order, and `ObjectUnionRead`
fetches a group of objects concurrently, so `p/a.csv` and `p/b.csv` arrive in either order. Rows are not affected:
`ObjectUnionRead.parse` walks the group by index, in name order. Test fault, provided a planted late answer for `p/a.csv`
still gives the rows of `a` before `b` (task 1.1 shows this first; if not, it is a product fault).
Fix: compare the content keys as a sorted list (duplicates kept); request count, list count and stat keys stay.
Catches: an edit that reads another set, or a different number, of objects than the create does.

**D2 SchemaHoldSpec line 302.** The unit closes when the SERVER's stream ends, which is when the last chunk is handed to the
socket, by contract ("until the bytes are written"). The body is about 4.5 MB; the sender's buffer alone may grow to 4 MB
(`tcp_wmem`) and the receiver's to 32 MB here, so the server can be finished while the client has read one element. Test
fault if the probe shows release after the server's last chunk was pulled and never before.
Fix: a client that cannot take the whole body: a small fixed receive buffer on its connection, 250,000 fields (about 19 MB,
as the sibling tests use), and a sink that takes the first element and stops pulling until the charge has been asserted.
Then it drains and checks the bytes as today. Catches: a unit closed when the response starts.

**D3 Shared log capture** (WebhookSigningSecretSpec; helps every user of the helper). `RootLogCapture` reads a plain
`ArrayList` (`ListAppender.list`) while other threads append: `ConcurrentModificationException`. Test fault. Fix: an
appender of our own over a thread-safe collection; detach first, then read a snapshot. `during` keeps its signature and
result. New: an OPEN form (`open(level)` gives a handle with a snapshot of the lines so far, and `close`), for D4 to D6.

**Late leaks (D3, D4, D5).** A line can arrive after a capture ended; today only luck catches it, in the next test. These
three specs guard secrets, so each gets a capture that stays open to the end of the spec and a LAST test that fails if any
value that must never be logged appeared in it at any time:
- WebhookSigningSecretSpec: opened in the "appear in no other answer" test, for that test's two secrets.
- OAuthTokenClientSpec: over the whole spec, for the secret and the text `ECHO`.
- OutboundHeadersNotQuotedSpec: over the whole spec, for the markers of D5's first group.
The last test reads only when 1.5 s (one named constant) have passed since the spec's last guarded call, measured from that call,
so a spec with a long tail waits for nothing. That bound is what the check covers: a line later than that is not seen, and the
code says so. It is an observation time of a new negative check, not a longer timeout. The capture runs at INFO, the production
level, except in WebhookSigningSecretSpec, whose capture is at `ALL` today and stays so. A comment says why the test must stay
last in the file. Each spec is shown red on a planted leak that comes at once and on one that comes 1 s after the call returned;
in OAuthTokenClientSpec both are planted in the logging test's own call, for the secret and for `ECHO`.

**D4 OAuthTokenClientSpec.** The client answers its caller, then logs `deadline` (`trySuccess(...)` before `logged`), so the
deadline test's line can land in the next test's capture; both use `conn-1`. CI run 52654801983 shows exactly this. Test
fault. Fix: the connector id becomes a parameter and the logging test has its own, so "exactly one line" is about its own
call; the secret and ECHO checks still run over every line. Catches: a line logged twice, a missing status, a quoted secret.

**D5 OutboundHeadersNotQuotedSpec.** The "read as it did before" tests also use default settings, whose parser DOES warn and
quote the shared marker; that line can arrive inside the next test's capture. Test fault. Fix: each test has its own marker,
and all markers differ within their first 8 characters (the last group compares `Marker.take(8)`). Three groups:
1. "never be quoted" (token URL, API, the two clients with their own connection): raw capture, in the spec-wide check.
2. "read as it did before" and the unknown coding pair: may be logged, in no check; `reading(pinned)` and
   `reading(before)` of one test use the same reply, so their equality is as strict as today.
3. "cannot be read at all": the raw event carries the text and `UnreadableReplyFilter` drops it at the console appender.
   These keep their check on what the console appender PRINTS and are outside the raw spec-wide check.
Catches: illegal-header warnings switched on for an outbound client.

**D6 WebhookSigningSecretBodySpec: NOT FIXED in this change.** The spec is exactly as on main. The first plan accepted a
reset after a complete answer. Under load the failure seen is a reset with NO answer: when the request's sending side ends
or breaks before the answer is ready, the server closes the connection (`evidence/d6-probe.txt`,
`d6-repeat-failures.txt`; Pekko HTTP binds with TCP `halfClose = false`). That is product behaviour, so no test edit is
honest here; it is parked for the owner. `Expect: 100-continue` does not help: the route does database work after the body
read, and holding only that work still resets all three cases (`d6-continue-probe.txt`).

**D7 SqlTlsPostgresSpec line 62.** With TLS 1.3 the client is done before the fake's thread returns from `startHandshake`
and sets `tlsCompleted`. Test fault. Fix in `FakePgTlsServer`: `settle()` opens a sentinel connection and waits (bounded,
failing on expiry) until the fake, which serves one connection at a time in arrival order, has served it; every earlier
connection is then over and the flags are final. The tests settle, then read. The negative checks become real: today they
can be read before the fake has seen anything. Catches: a StartupMessage sent after a refusal, on this or a second connection.

**D8 SqlRowReaderSpec "never both".** On a deadline the timer hands the abort to a kill thread. When that thread wins the
`aborted` flag, `read` can return its deadline error before the kill thread has recorded `abort`: the count is 0. Test
fault, the outcome itself is right. Fix: on a failed read wait for the fake's `abortLatch` (bounded, failing on expiry).
The review showed that the loop's success side caught nothing (0 of 400 on two mutations), so the test also gets the two
sides of the line on purpose:
- the finish LOSES: exists as its own test ("report a deadline, not a success ..."); mutation m1 (the finish ignores its lost
  compare-and-set) turns that one red, and the change says so;
- the finish WINS, then the deadline passes: ten instant rows, a 2 s deadline, and a new `onClose` hook of the fake that
  waits in `ResultSet.close()` on `abortLatch` until 500 ms past the deadline. The timer is still armed there. The read must
  succeed, with 0 aborts. Mutation m2 (the timer aborts without its compare-and-set) records an abort there: red. The wait
  ends on the abort itself, so nothing about the timer's or the kill pool's queue is assumed. A read that does not succeed
  there fails the test with a clear message; it never skips.

Two other tests of the file fail under the same plant, and are NOT changed: "stop a steady slow stream promptly ..." and
"abort from the reader thread ...". With D8's wait added they still fail, on their order check: the abort is recorded after
`rs.close` (`evidence/b-rowreader-order.txt`). When the timer's kill thread has taken the `aborted` flag, the reader's own
`abort()` returns at once and closes the result, against `SqlRowReader`'s "the connection is aborted BEFORE the result is
closed". A product fault (reported; the check stays). The second test's comment, that the blocked abort keeps the deadline
thread busy, is out of date since HEL-1987 D10, so either path can win there.

**D9 WideRowRunSameHashSpec R2.** The figure is the CPU of the whole process. Alone the read costs about 70 ms against a
600 ms map; late in a full run it cost 290 ms every time, and the ORDINARY control cost 180 to 260 ms instead of 30 to 40,
so the extra is not the same-hash work. A planted large heap shows a possible source, not the one seen. Test fault. Fix:
`excessBelowHashedMap` with the ordinary-names read as twin, as R1 does, at the SAME 0.5. Catches: a map built over the
names (at least 1.0 more). Two proofs before it is accepted. (1) That fault planted in the read path is red. (2) 40 paired runs
on correct code, 20 alone and 20 with the planted heap, each giving the plain and the excess ratio from the same readings, with
mean, standard deviation and maximum of both, per condition and over all 40 (a full CI process is a mix of both conditions).
Pass: over all 40 the excess's standard deviation is not larger than the plain ratio's, AND its largest value is at most 0.35
(a margin of 0.15 to the limit). The per-condition figures are reported as they are. If it does not pass: stop and report.

Added later, the cause one level down (the "control" test failed in another lane's full run, 710 ms against a 710 ms map):
`RequestCpu` read process CPU, which includes the collector's and compiler's threads. In one long test JVM an ordinary run
of about 215 ms read 960 to 1180 ms, 700 to 940 of it on collector threads (`meter-before-shard.txt`). The meter is now the
process CPU less those threads (`JvmThreadCpu`, `/proc/self/task` by name); limits and formulas are unchanged, and the
excess above stays. A sum over `ThreadMXBean`'s live threads was not used: Java threads ended inside measured windows, and
a thread that starts and ends inside one is never seen, so its work would be lost. Here every doubt reads high: a dead
application thread stays in the process figure, and a JVM thread is subtracted only if both readings, taken inside the
process window, saw it. After: `meter-after-shard.txt`, both faults red in `mutation-meter.txt`.

**D10 SqlHostSeamSpec.** The pair takes a free port on 127.0.0.2 and assumes the same port is free on 127.0.0.1, where almost
everything on the machine lives. Test fault. Fix: one helper in test support that takes the port on 127.0.0.1 FIRST and then
binds it on an address only this helper uses (127.0.23.26, named once, with a comment; other specs do use 127.0.0.2). The kernel does not
hand out a port a wildcard or 127.0.0.1 socket holds, and a second user of the helper holds another 127.0.0.1 port. Not a
retry, no loop. `SqlConnectorRebindingSpec` has the same pair and uses the helper too.
Catches: a driver that looks the name up itself, or resolves twice.

**D11 hel1684 "Discard ... with no request".** Both CI failures show one `GET .../steps/:id/preview`. The page asks for step
1's saved rows on load and the test edits without waiting. When the answer arrives DURING the draft it is stored but not
held, and after Discard the page asks for it again. This is a small PRODUCT fault against `pipeline-draft-mode-ui` ("SHALL
send no request of its own"; the exception is a step first opened while the draft existed). It was reported with proof; the
owner answered "Steady test, no ticket". So the product and the spec text stay as they are, and the test waits for step 1's
saved rows on the page before the first edit. The wait is in the Discard tests, not in the shared `openPipeline`. The PR says
plainly that a late answer during a draft makes the page read those rows once more after Discard, that this goes against the
spec, and that the test no longer covers it. The recording and its strict `toEqual([])` stay exactly as they are.
Catches (both shown red): dropping the held rows, and a step preview or `draft-preview` that Discard itself triggers.

## Proof, for every test

1. Red on the planted cause, raw output committed. 2. The same plant green after the fix. 3. Red on the product fault it
guards (mutation, reverted, never committed). 4. Repeats under two busy processes at `nice -n 19`: 50 runs of a spec under
10 s, 20 of a slower one; the browser: 20 runs of the "+ lane step" case, 5 of each other Discard case. One failure in
twenty would show in 50 runs with 92% likelihood; the planted red is the main proof, not the count.

## Risks / Trade-offs

- D3 touches a helper of 19 specs, D7 a fake of 4 -> run each user once.
- About 60 other specs read a plain `ListAppender` themselves -> not in scope, named in the PR.

## Planner Notes

- Self-approved: `skip_specs`, since no requirement changes; the spec-wide checks, because own markers alone check less.
