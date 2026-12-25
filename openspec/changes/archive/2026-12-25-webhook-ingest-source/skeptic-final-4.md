## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed `113ebd5232d33c964a78e3e4eb4139637ff1824b` (PR #1584) against live base `d398d6561446ca3c7d00fd19c2314d32dede6811`, still the tip of
`origin/main` at the end of this review. V170 is still free there.

I found no accepted delivery that cannot be previewed or run, and no wrong claim in D12.

**Not merge-ready yet:** PR check `backend (0)` was still pending on this head when I finished. Every other check passed.

### What I verified (with evidence)

Live server on 6036/8943, database `helio_hel604`, `webhookSource=owner` for my run only. Raw output is in the main checkout under
`.concertino/runs/HEL-604/evidence/.concertino-sk4/`.

**D12, by code.** I went through the size and count limits in `domain`, `services`, `infrastructure` and `api`, and the run, snapshot, history and preview paths.
- The "about 255 MiB" claim is right. The rows claim comes to 127.25 bytes per body byte for one-digit values. The nearest other shapes I worked out (short distinct
  keys, empty names) come to about 75 to 92. The pool is 352 MiB, and a run's group claim is capped at the pool.
- Row width is checked with the engine's own flattening, measure and constant, over the same map paths.
- The snapshot write is one statement per row, so many small rows cannot pass a parameter limit.
- The history summary cuts text at 256 characters without splitting a surrogate pair (also tested live).
- I found no missing limit that a run, a preview or an Output applies to stored rows.

**D12, live** (`q1.txt`, `q2.txt`, `q4.txt`, `q5.txt`). 28 different accepted bodies, each taken through preview, a real run and a table Output's rows. All answered `200`.
Most also went through sample, analyze, and the rows, history and filter capabilities of a table, a metric and a chart Output.
- Near 2 MiB: arrays of digits, numbers that grow when stored (`1e9`, `0e9`), empty arrays, empty strings, empty-name objects, about 260,000 distinct keys, and keys nested about 50 deep.
- 10,000 rows of 33 fields, a sum that overflows a double, `1e999`, both ends of a double, names holding quotes, `?`, `%` and `->>`, 1,000 columns under a 390-character
  parent name, and one row near the width limit.
- The slowest delivery took 0.51 s and the slowest run 1.36 s, against a 20 s request limit.
- In `q1.txt` the `!!` marks are my probe asking `distinct-values` for a column those bodies lack (`400`). They are not failures.
- Text that doubles when escaped and passes the row width is a `422`, and the earlier rows are kept.

**Names or values that share one hash code** (`q4.txt`). 24,000 such keys inside an array took 0.15 s, against 0.09 s for random ones, and every read was fast. At the top level, and in a map, they are the
fixed `422` in under 0.1 s.

**The endpoint again, on this commit** (`q3.txt`).
- 11 refusals (no token, wrong, unknown or garbage id, a dataset's id, another source, another user's source, brackets, quotes, Basic, query string) were byte-identical apart from the date.
- The token got `401` on five other routes. Another user got `404` on all three token operations.
- Rotating while a body was being sent gave `401` and kept the rows; the control gave `200`.
- Ten deliveries at once left one whole payload with its own columns.
- Flag off: create and token creation `403`, a valid token gets the same `401`, and preview, status and revoke still work.
- Deleting a source removed its payload and its token.
- The server log held no `helio_whk_` text and no error line.

**With pipeline deletion (merged from main).** A delivery's auto-run fired and succeeded. I then deleted the pipeline while seven deliveries were arriving: `204`, all seven `200`, and no
saved row, debounce row or unarmed delivery was left.

**The shared parser setting.** It only raises the longest number accepted from 100 to 400 characters. The other default parses of stored text hold configs, layouts, schemas and journals. `run12` and `run13` in `red-run/` show
the new tests failing before their fixes (3 and 5 failures).

**The rest of the change.** I re-read V170, the token and write transactions, the arming code, the routes, the schemas and the docs, and found nothing new. AC1 to AC6 are met.

**UI.** No frontend file changed since round 2. The source page looks right in dark and light at 1280 px and in light at 390 px (`on-dark.png`, `on-light-390.png`). The only console error is the `401` before sign-in.

**Gates I ran.** `testOnly` for webhook, V170, RLS guard, debounce, auto-run, pipeline deletion, password reset and history: 624 passed, 0 failed, 70 suites.

**Not run or repeated by me:** jest, lint, e2e and the rest of the backend suite (I rely on PR CI and evaluation-9); refusal timing, stalled senders, the run-budget test, and the password-reset races
of rounds 1 and 2; heap under many deliveries at once (evaluation-8 measured it).

Servers are stopped, and my test users and their rows are deleted.

### Verdict: CONFIRM

This is a verdict on the change alone. Who may merge it is being settled elsewhere.

### Non-blocking notes
1. D12 could add one line for time: a manual run must answer inside the 20 s request limit. Nothing came near it, so this is only for completeness.
2. Payload history was not covered by my probes: the field I sent did not turn it on. For that row I rely on `WebhookLongNumberReadSpec`, which passed in my run, and evaluation-9.
