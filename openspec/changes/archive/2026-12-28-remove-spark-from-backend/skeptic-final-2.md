## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed: d36e7bb1502562f1fc88ef2caa119c46ed18d9c3. Base, resolved live: 43f1d4a9e.

My round 1 CONFIRM was wrong: it missed `scala-reflect`. This round looks for a second fault of that kind by watching the packaged jar run and fail, not by reading its contents again.

### What I verified (with evidence)

**1. The built image against broken providers, compared with the base jar (new).** I put fake providers on a private Docker network with a public-looking address range. The egress guard let the server through, so REST, SQL, BigQuery, S3 and Snowflake ran on the packaged jar over their real host names and TLS; `proof.md` lists these as not run. Settings as in production: 1 CPU, 3 GB, `LOG_FORMAT=json`, GCS uploads through a metadata server, no added flags. The JVM logged every class it loaded and every exception thrown inside it, swallowed ones included.

- Sources: GCS, S3, BigQuery, Snowflake, REST with a token, REST with client credentials. Also Google sign-in, the Twitch callback, Resend mail, Claude, upload storage and the metadata server.
- Faults, for each of the first group: HTTP 401, 403, 404, 429, 500 and 503, HTML instead of JSON, an empty body, bad gzip, a reply cut short, a dropped connection, a redirect to the metadata address, and no answer at all.
- SQL: a real PostgreSQL read; wrong password, database, port and host; a bad query; division by zero; a query over the time limit; a session killed mid-query; missing TLS; five MySQL faults.
- Parquet: all 18 fixtures as GCS objects, read by the real child process. Readable ones read; brotli, encrypted, truncated and hostile ones are refused with the usual messages.
- The server's own database sessions killed five times: 500 or 503 while it lasted, then `GET .../outputs` and `/health` answer 200.

Result: about 500 result lines on each jar. They differ in three, all timing: two stored-CSV runs that end just inside or outside the 20 s request limit, and one 503 while the database sessions were being killed. The Claude faults give the same 24 lines on both. No `NoClassDefFoundError`, no refused reflective access, and no failed lookup of a class that only the base jar has. Every class came from the backend jar or the JDK. Peak about 860 MiB, against 935 MiB on base.

One earlier full run also answered 503 to the upload right after the metadata server hung. I repeated that case four times across the two jars and it recovered at once each time; the repeat full run was clean too. The log shows uploads still queued behind the hung request.

Results: `/home/matt/Development/helio/.concertino/runs/HEL-2309/evidence/.concertino/scratch/HEL-2309/skeptic2/net/log/a6-results.txt` (final) and `b1-results.txt` beside it (base). Scripts: `.concertino/scratch/HEL-2309/skeptic2/net/`.

**2. Specs nobody had run on the jar.** 221 of the 829 specs left out of `jar-specs.txt`, chosen for database access, failures, timeouts and authentication, with the jar first on the class path and no `--add-opens`: 2,145 passed, 0 failed, 3 canceled. The JVM resolved about 1.5 million class references. None goes from a server class to a class outside the jar and the JDK, apart from Mockito's own hooks in mocked classes. Control: the same log does report the one expected failed lookup (`org.apache.logging.log4j.Logger`), so it can see a missing class.

**3. Other differences between the jars.** The manifests are identical and neither is multi-release. All 726 non-class files that left belong to libraries that left (mostly joda-time, ivy, rocksdb, avro, servlet). The jar in `helio-hel2309:after` is the saved final jar, byte for byte.

**4. The guard: good enough to merge.** It was red without `scala-reflect` and, with the evaluator's own fault, without `janino`. It costs about 10 s. The two possible false alarms **need not be fixed before the merge**: each can only appear on a dependency change, names the class, is settled by one line, and cannot hide a real fault. Its real limit is the one `libraries.md` states: a class name built at run time, or a class that neither class path has. Parts 1 and 2 above cover that for this change.

**5. The full suite.** The record matches its log: 16,840 passed, 1 failed, 27 canceled, 1,583 suites on 7e2432ff4. Only the change folder differs since. I accept the one failure as noise. The case compares CPU time with a baseline measured in the same loaded JVM: 710 ms against 720 ms. Alone on the same commit it took 200 to 260 ms, and this change touches nothing it measures. CI must pass it; a second failure there is a finding.

**6. Acceptance criteria.** Both D7 commands at HEAD print only what the design and ticket comment 2 allow. The rest of my round 1 table holds, with 137 libraries and 241 MB now.

Not covered: Google Sheets reads (its flag needs a setting I left out), live providers, and hours of running. Everything I started is stopped and removed: containers, network, keys.

### Verdict: CONFIRM

### Non-blocking notes

- The guard could print stale reviewed lines instead of failing on them, and could ignore annotation types. Do it when it first bothers someone.
- Seen in passing, not from this change: a PostgreSQL source with a `NaN` in a float column fails as "SQL execution failed" (`SqlRowReader.scala:115`). This change does not touch that file. Worth a ticket.
- Use 22 pins, not 23, in the squash message and the PR.
