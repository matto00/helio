## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=0`.

### What I verified (with evidence)

- **Account deletion (D8, spec, task 5.10): FALSE.** See change request 1.
  - `docs/user-reference-inventory.md` lists `pipelines.owner_id`, `outputs.owner_id`, `panels.owner_id`, `dashboards.owner_id` and the alert tables as
    `NO ACTION`, and says "**No application code deletes users today**" and "Blocked, nothing deleted: a user who owns a dashboard, panel, pipeline, output ...".
  - `V119OwnerFkMigrationSpec` pins it: "reject, intact, deleting a user who owns a pipeline (own source, 1-step lane)".
  - `V32__pipelines_owner.sql:21` declares the key with no ON DELETE, and no later migration changes it.
  - The catalog of a migrated database agrees: `pipelines_owner_id_fkey|a` (`a` = NO ACTION). I read this from `helio_hel604`, catalog only and read-only,
    because this lane's database is still empty.
- **Sheets refreshes before it takes a lock: TRUE.** `GoogleSheetsTokenProvider.refresh` calls Google, then `storeRefreshed` locks. It is not safe for
  rotating tokens, so the D5 lease is needed. The generation check matches the existing `startedFrom` pattern.
- **Sheets grant and state shapes: TRUE.** V165 and the two repositories match D3 and D4. The state repository differs from a shared one only by table name.
- **`PinnedExchange.resolve` / `apply`: TRUE**, and they take the timeout and guard functions D7 needs. `apply` may answer up to `TeardownBound` (5 s) after
  its deadline, so a 5 s refresh call can take about 10 s, plus the lookup. That still fits a 20 s lease.
- **`RunHeartbeatActor` shape: TRUE** (re-arms only after the previous pass ends). `FOR UPDATE SKIP LOCKED` claims have a precedent in `StoredObjectDeletionRepository`.
- **V171: TRUE.** V170 on `feature/webhook-ingest-source/HEL-604` has exactly V169's list plus `webhook`. HEL-587's branch adds no migration.
- **Flag, brand and registry claims: TRUE.** Readiness settings live in `FeatureFlagWiring`; off messages are recognised through `isLimitError`; the
  brand list allows a generic icon with a no-mark record.
- **Unverified items U1 to U6:** the design depends on none of them being settled one way. Single-use tokens are assumed (the safe reading), an unknown refusal
  keeps the grant, and only an empty array counts as offline.
- **Ticket coverage:** every acceptance criterion has a design section, a spec scenario and a task. No scope drift.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Verdict: REFUTE

### Change Requests

1. **Deleting a user does not cascade to pipelines, snapshots or history; the database refuses it.** design.md D8 says "Deleting the Helio account cascades from
   `users`: grant, states, credentials, sources, pipelines, snapshots and Output history". The spec scenario "Account deleted" (twitch-oauth-grant) starts from "a user
   whose pipeline has saved follower rows is deleted", and task 5.10 wants that state created by a real run first. That `DELETE FROM users` fails with SQLSTATE 23503 and
   deletes nothing, so the scenario cannot pass as written. No application code deletes users either. Required:
   - Correct D8: what cascades from `users` (grant, states, credentials, sources), what blocks, and that Helio has no account deletion today (HEL-1301).
   - Rewrite the requirement, scenario and task 5.10 so they are true and testable. For example: a user with a grant and sources but no pipeline is deleted and nothing of
     theirs remains; and for a user with a real run, deleting the pipelines first and then the user leaves no snapshot, history, source, grant, state or credential row.
     The spec must name that order.
   - Do not change the `NO ACTION` keys in V171 to make the scenario pass; that is HEL-1301's design.
   - The driver ruling ("a test proves that deleting the Helio account removes the grant and the stored rows") rests on the same false premise. Tell the driver.

2. **A validation claim can expire while its grant is still queued, so two instances can validate one token twice.** D6 claims 50 grants at once for 1 minute and
   checks them 4 at a time. That is 13 rounds. At a 5 s limit per call, the figure D7/D8 use elsewhere, a slow Twitch makes the last rounds start at about 60 s, later still
   with the 5 s teardown bound or a refresh after a 401. This breaks the driver ruling and C9. D6 also never states the validate call's limit. Required:
   - State that limit, and make the claim outlast the worst-case pass (claim in small batches or one grant as a worker frees up, or a longer claim), with the arithmetic shown.
   - Give the claim an id, as the refresh lease has. Write a result (`last_validated_at`, login, 401 handling) only if the claim and the token generation are still the ones the
     check started from. Otherwise a late 200 for the old account can overwrite the login of a grant the user has just reconnected.
   - Extend test 5.5: a slow fake, two instances, a full batch, and exactly one validation per token.

3. **What a read does after a failed validation is unclear, and one reading blocks reads for up to a minute.** D6 says a read that finds the claim taken "waits for its result as in
   D5.4", but D5.4 waits for a generation change or a released lease. A successful validation changes neither, and a failed one appears to keep its claim until it expires. So
   one timed-out check could make every read of that user wait out its 15 s and fail for the rest of the minute, though Twitch has recovered. Required: say which column change ends the wait
   on success, and that a finished check releases its claim whatever the outcome (or that waiters fail at once). Add a test for a read right after a failed validation.

4. **Background checks while the flag is off are undefined.** D6 stops the actor only when client settings are missing. With settings present and `twitchSource` off for a grant's owner,
   one implementer would keep validating and refreshing and another would not. C2 and the flag requirement read as if nothing should reach Twitch; F6 says a maintained session must be
   validated. Required: pick one in D6 and the spec, give the reason, and cover it in 5.5 or 5.9.

5. **V171 needs an explicit grant to `helio_privileged` for the validation claim.** D6 claims on the privileged pool, and D3 lists the migration's contents without a GRANT. V102, V105, V113,
   V115, V116 and V170 all grant explicitly; V105's comment says a missing grant shows only in production because tests connect as a superuser. V165 has none because
   Sheets never uses that pool. Without the privilege, background validation would fail silently in production, the case F6 warns can end in a revoked API key. Required: add the GRANT (SELECT and
   UPDATE on `twitch_grants`) to D3 and task 2.1, and have the non-superuser spec run the claim as `helio_privileged` with the default privileges removed.

### Non-blocking notes

- D8 says follower rows are kept "only" in node snapshots and Output history. An `upsertsource` step also writes a pipeline's rows into a dataset source (`dataset_rows`), which outlives the pipeline. The form text "saved
  rows stay until the pipeline is deleted or its history expires" is then not quite true. Add this case to D8 and soften the wording.
- D8's 30/90/365 days cover Output history points. Full row payloads follow `PayloadHistoryConfig` (free none, beta 10 runs / 7 days, owner 30 runs / 30 days). Name both.
- A refresh that times out after Twitch rotated the token costs a reconnect, just as a process death does. Risks names only the process death and says "No client can avoid this". The 5 s limit
  makes it likelier than it need be, and D5.5 already separates the refresh from the read's deadline. Consider about 10 s with a matching lease, and list the risk.
- D5.1 should say that the replaced credential rows are deleted in the same transaction, that a waiter which finds its credential gone re-reads the grant, and that a refresh reply with no `refresh_token` (F4 says it "may
  change") keeps the old token.
- D5.4: after a failed refresh every waiter may claim in turn, so 8 waiting reads can send 8 refreshes one after another during an outage. This is bounded by the 15 s deadline, but consider letting waiters fail with the holder.
- D6 "oldest check first" with failed grants left due means 50 grants that always fail would be picked in every pass ahead of the rest. Order by last attempt instead.
- D2: say that `channel` comes from the source's config, live and offline alike, so a Twitch rename cannot change it between reads.
