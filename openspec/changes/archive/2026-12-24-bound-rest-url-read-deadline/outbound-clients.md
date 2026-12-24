# Outbound clients of the backend (HEL-2253 AC5)

Every place `backend/src/main` opens a network connection, after this change. "Gap" means: no single bound ends a call to a peer that stalls
(never answers, or sends bytes slowly enough to reset every idle timeout). Only the first table is fixed here; nothing else is changed.
Paths are under `backend/src/main/scala/com/helio/`. Found with `git grep` for `singleRequest`, `connectionTo(`, `DriverManager`,
`refreshAccessToken`, `StorageOptions`, `SparkSession` and the call sites of `PinnedExchange` and `GuardedObjectFetch`.

## Fixed by this change (one deadline, connection closed)

| Client | Where | Who chooses the host | Bound on lookup, connect, headers, body | Held meanwhile | Gap |
| --- | --- | --- | --- | --- | --- |
| REST reads: preview, infer, create, dry run, ephemeral; paged; unpaged run; Google Sheets | `domain/connectors/RestRequestIssuer.scala:161` | user (Sheets: fixed Google host) | one deadline per request, 60 s; paged also the 120 s budget; unpaged also 60 s + `maxWaitSeconds` over retries | large-read permit, or principal slot and body reservation; rows-pool claim on a run | no |
| REST connection test | `domain/connectors/RestRequestIssuer.scala` (`runTest`) | user | 15 s | nothing (no permit, slot or reservation) | no |
| URL source fetch: text, PDF, image, CSV | `services/sources/ContentSourceSupport.scala:187` | user | 60 s | nothing (no permit, slot or reservation) | no |
| BigQuery API requests | `domain/connectors/BigQueryConnectorDriver.scala:168` through the REST issuer | fixed Google host | what is left of the read's 30 s | principal slot, body and parse reservations, rows claim | no |

The one thing the deadline cannot end is the host lookup: the caller is answered and all capacity released at the deadline, but one
blocking-IO thread stays busy until the OS resolver gives up (`services/sources/PinnedExchange.scala`, `resolve`).

## Already bounded

| Client | Where | Who chooses the host | Bound | Held meanwhile | Gap |
| --- | --- | --- | --- | --- | --- |
| S3 and GCS object requests (`GuardedObjectFetch`) | `domain/connectors/GuardedObjectFetch.scala:129`; callers `S3ObjectStoreClient.scala:72,79`, `GcsObjectStoreClient.scala:43,50` | S3: user (`endpoint`); GCS: fixed Google host | one deadline per request (connect, TLS, headers, body), the read's 15 s | large-read permit, rows claim | no, except the host lookup, which runs on the calling thread outside the deadline |

## Not fixed: has the gap

| Client | Where | Who chooses the host | What bounds connect, headers, body today | Held meanwhile | Gap |
| --- | --- | --- | --- | --- | --- |
| SQL source connect, PostgreSQL and MySQL JDBC (reads, connection test, inference) | `domain/connectors/SqlConnectorDriver.scala:157` | **user** | TCP connect 10 s (pgjdbc); after TCP, nothing (`loginTimeout=0`, no `socketTimeout`), except pgjdbc's 5 s wait for the SSL answer in `verify` mode. MySQL sets no connect or socket timeout. The read deadline starts after the connection exists | a blocking thread; the rows-pool claim on a read | **yes, measured** |
| Google OAuth sign-in: token exchange, then profile | `api/routes/auth/OAuthRoutes.scala:77,101` | fixed (Google) | Pekko client defaults: connect 10 s, idle 60 s; no total. The server's 20 s request timeout answers the user but does not abort the call | the request's futures and the connection | yes |
| Google Sheets OAuth: code exchange and refresh | `services/googlesheets/GoogleTokenClient.scala:78` | fixed (Google) | as above; no total | a refresh runs inside a Sheets read's scope, before its slot: an opt-in read holds the large-read permit and a run its rows-pool claim (read from the code, not measured) | yes |
| Claude API: `send`, `sendTool` | `infrastructure/ai/HttpClaudeTransport.scala:80,104` | fixed (Anthropic) | connect 10 s, idle 60 s, body 60 s (`toStrict`); headers bounded only by idle | the assistant turn or authoring request | yes (headers) |
| Claude API: `stream` | `infrastructure/ai/HttpClaudeTransport.scala:125` | fixed (Anthropic) | connect 10 s, idle 60 s; no total | the streaming request | yes |
| Resend email | `infrastructure/email/HttpResendEmailSender.scala:63` | fixed (Resend) | connect 10 s, idle 60 s, body 30 s (`toStrict`); headers bounded only by idle | the sending request or job | yes (headers) |
| google-auth token exchange (BigQuery, GCS) | `domain/connectors/GoogleServiceAccountToken.scala:40` | fixed (Google token endpoint, pinned in code) | the library's own per-attempt HTTP timeouts and retries (not verified here); no total. The read's deadline stops waiting for it but does not abort it | a thread, inside `blocking`; not the read's capacity once the read has timed out | yes |

## Operator-chosen endpoints (not reachable by a user's choice of host)

| Client | Where | Bound | Gap |
| --- | --- | --- | --- |
| Application database pools (Slick/HikariCP, Cloud SQL socket factory) and Flyway migrations | `resources/application.conf`, `app/Main.scala` | pool acquire 5 s; no socket timeout set in the config read here | not assessed |
| Run-notification listener (`LISTEN`) | `api/routes/pipelines/PipelineRunNotifyBus.scala:187` | none set; its own thread | not assessed |
| Uploads on Google Cloud Storage (Google SDK) | `infrastructure/storage/GcsFileSystem.scala:90` | SDK defaults (not verified here) | not assessed |
| Spark master (`SPARK_MASTER`), connected at boot | `spark/SparkJobSubmitter.scala:38` | Spark's own. No caller of `submit` was found | not assessed |

## Measured: the SQL connect

`probes/sql-silent-server-probe.scala.txt` (a throwaway spec, run once, output in `probes/sql-silent-server-probe.txt`) connected to a
loopback server that accepts TCP and never sends a byte, waiting 25 s:

- `postgresql`, `tlsMode` verify: ended after 5.1 s (pgjdbc's SSL response timeout). A server that answers the SSL request and then stalls
  was not measured.
- `postgresql`, insecure: still pending after 25 s.
- `mysql`, verify and insecure: still pending after 25 s.

The other rows are from reading the code and the client settings, not measured.
