## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=1`.

### What I verified (with evidence)

- **D8 guarantee 2 (deleting the pipelines leaves no snapshot): FALSE.** See change request 1.
  - `node_snapshots` has no foreign key: V94 lines 254-277 say so on purpose, and V98 only adds a plain `root_id` column. The catalog of `helio_hel604` (V170,
    read-only query) shows 0 foreign keys on the table and no user trigger on `pipelines` or `node_snapshots`.
  - `PipelineWriteOps.delete` locks panels and deletes the `pipelines` row, nothing else. `PipelineService.delete` adds only an audit event.
  - The remaining `DELETE FROM node_snapshots` statements in `backend/src/main/scala` are all scoped to a node, step or root of a live pipeline.
  - V98 lines 165-169 state it: "nothing deletes `node_snapshots` when a pipeline is deleted ... so stale orphans can and do accumulate".
  - The other stores do cascade: `node_payload_history.pipeline_id`, `outputs.pipeline_id`, and `output_snapshot_history.output_id`, all `ON DELETE CASCADE`.
- **D10 and the connector-brands delta against the brand invariant: CONTRADICTION.** See change request 2. `ConnectorBrandRegistry.violations` has the case `(None, true)`: "is oauth2 but names no oauthProvider".
  `ConnectorBrandRegistrySpec`, `GcsRegistrationSpec`, `S3RegistrationSpec` and `BigQueryRegistrationSpec` all assert `violations(all) shouldBe empty`. HEL-604's branch keeps the rule.
  Round 1 marked the brand claim TRUE; it checked only the generic icon rule.
- **Privileged claim (D3, D6): sound.** V161 grants `SELECT, UPDATE ON users` to `helio_privileged` explicitly, so the join on `users.tier` works with default privileges removed. `users.tier` is a stored column
  and `FeatureGate` resolves a flag by tier only, so the join gives the same answer as the gate.
- **PinnedExchange figures (D5, D6): TRUE.** `TeardownBound` is 5 s and `resolve` and `apply` each take a limit. A 10 s refresh limit plus 5 s fits the 30 s lease. A validation (10 s), then a full wait on someone else's 30 s lease, fits the 60 s claim.
- **Waiting rules (D5.4, D6): no deadlock.** A validation holder may wait on a refresh lease; a refresh holder never waits on a validation claim.
- **PayloadHistoryConfig (D8): TRUE.** Free 0, beta 10 runs / 7 days, owner 30 runs / 30 days.
- **V171 list: TRUE.** V170 on HEL-604's branch is V169's list plus `webhook`. origin/main ends at V169.
- **Guarantee 1 (user with a grant and sources, no pipeline): consistent with the keys.** `connector_credentials.user_id` and `data_sources.owner_id` are CASCADE.
- **U1 to U6:** still nothing relies on one of them being settled one way.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Prior change requests

skeptic-design-1.md #1: "**Deleting a user does not cascade to pipelines, snapshots or history; the database refuses it.**"

- "Correct D8: what cascades from `users` (grant, states, credentials, sources), what blocks, and that Helio has no account deletion today (HEL-1301)." — RESOLVED (D8 "Deleting the Helio account").
- "Rewrite the requirement, scenario and task 5.10 so they are true and testable. For example: a user with a grant and sources but no pipeline is deleted and nothing of theirs remains; and for a user with a real run, deleting the
  pipelines first and then the user leaves no snapshot, history, source, grant, state or credential row. The spec must name that order." — UNRESOLVED. The artifacts follow the example, but its second half is itself false:
  snapshots survive a pipeline delete. The error came from the round 1 report; the scenario still cannot pass. See change request 1.
- "Do not change the `NO ACTION` keys in V171 to make the scenario pass; that is HEL-1301's design." — RESOLVED (D8: "This change does not alter those keys").
- "The driver ruling (\"a test proves that deleting the Helio account removes the grant and the stored rows\") rests on the same false premise. Tell the driver." — RESOLVED as far as the artifacts can show (ticket.md records the
  correction and "the driver was told"). I did not see the message itself.

skeptic-design-1.md #2: "**A validation claim can expire while its grant is still queued, so two instances can validate one token twice.**"

- "State that limit, and make the claim outlast the worst-case pass (claim in small batches or one grant as a worker frees up, or a longer claim), with the arithmetic shown." — RESOLVED (D6 "Claimed, one grant at a time": 5 s plus 5 s inside 60 s, never queued).
- "Give the claim an id, as the refresh lease has. Write a result (`last_validated_at`, login, 401 handling) only if the claim and the token generation are still the ones the check started from." — RESOLVED (D3 `validation_claim_id`; D6 second bullet).
- "Extend test 5.5: a slow fake, two instances, a full batch, and exactly one validation per token." — RESOLVED (task 5.5).

skeptic-design-1.md #3: "**What a read does after a failed validation is unclear, and one reading blocks reads for up to a minute.**"

- "say which column change ends the wait on success, and that a finished check releases its claim whatever the outcome (or that waiters fail at once)." — RESOLVED (D6 "On read" and "Finished checks release their claim").
- "Add a test for a read right after a failed validation." — RESOLVED (task 5.5; spec scenario "Twitch cannot answer").

skeptic-design-1.md #4: "**Background checks while the flag is off are undefined.**" ... "Required: pick one in D6 and the spec, give the reason, and cover it in 5.5 or 5.9." — RESOLVED (D6 "Who is checked", with the reason; spec scenario
"Flag off for the owner"; task 5.5; the unchecked window is listed under Risks).

skeptic-design-1.md #5: "**V171 needs an explicit grant to `helio_privileged` for the validation claim.**" ... "Required: add the GRANT (SELECT and UPDATE on `twitch_grants`) to D3 and task 2.1, and have the non-superuser spec run the claim as
`helio_privileged` with the default privileges removed." — RESOLVED (D3, task 2.1).

### Criterion drift

Unchanged. Both criteria read as round 1 recorded them.

### Verdict: REFUTE

### Change Requests

1. **Deleting a pipeline does not delete its `node_snapshots` rows, so saved follower names outlive the pipeline and the user.** This breaks D8 guarantee 2, the requirement "Nothing Twitch-specific SHALL outlive the user's pipelines and
   user row", the scenario "User with saved follower rows deleted", and the second half of task 5.10. It also makes the promise to users false: D8 and "The form says what is kept" say saved rows stay until the user deletes the pipeline that
   holds them. Nothing would ever remove them. For other people's names this must not ship as written. Required, one of:
   - **(a), recommended:** plan the deletion. In `PipelineWriteOps.delete`, delete the pipeline's `node_snapshots` rows in the same transaction, after the ownership check and BEFORE the `pipelines` row (the RLS delete policy is
     `helio_can_access_pipeline(pipeline_id)`, which needs the pipeline to exist). Say what happens when a run is still writing: without a foreign key its snapshot write can commit after the delete and leave the rows again. State the guard or
     lock that stops this, or name the gap. Add a design line, a task and a test that goes red on main today. It applies to every kind of source, so record it in the proposal and tell the driver.
   - **(b):** if the driver rules (a) out of scope, correct D8, the requirement, the scenario, task 5.10 and the form text to say that the last run's rows remain after the pipeline is deleted, and raise that to the driver, because it does not
     meet the ruling that the stored rows are removed.
   - Say that no existing orphans need cleaning for Twitch (no Twitch row exists yet), so no data migration joins V171.

2. **The planned brand entry is rejected by the brand invariant.** The connector-brands delta wants `authTypes` exactly `oauth2`, no `defaultBaseUrl` and no `oauthProvider`. `ConnectorBrandRegistry.violations` reports that as "is oauth2 but
   names no oauthProvider", so four existing specs go red. Setting a provider instead trips the next rule (a pinned base URL is required), and `CreateConnectorModal` treats a brand's `oauthProvider` as an `oauth2` connector, which D1 says Twitch does
   not have. No artifact mentions this. Required:
   - Decide it in D10. For example: the provider and base URL rules apply only to `oauth2` brands of a kind that reads through a Connector (`rest_api`); a brand whose own kind holds the grant names neither. The rule must still reject a
     `rest_api` `oauth2` brand with no provider.
   - Add it to the delta and to task 3.5, with a test for both sides.
   - `ConnectorBrandRegistrySpec` takes `ConnectorBrandRegistry.all.last` as its Sheets brand. "The brand list SHALL end with `twitch`" changes what that is. Plan to select Sheets by id there, and say that C6 ("Sheets specs unedited") does not
     cover this file, or place `twitch` before `google_sheets`.
   - The comment on `ConnectorAuthType.OAuth2` ("Implemented for the `google_sheets` provider ONLY") and the same line in the connectors README need updating.

### Non-blocking notes

- D6: a result is written only where the claim id and `refresh_credential_id` are both unchanged, but a 401 followed by a good refresh changes `refresh_credential_id`. Say that the claim is released by its id alone, or by the refresh's own store.
- D7: `PinnedExchange` may answer up to 5 s after its limit. "A whole read SHALL end within 15 seconds" therefore needs a limit of at most 10 s on the last request, or a race against the read's deadline. Say which.
- D6 "The capacity is 50 a minute" is the ceiling. A pass starts 60 s after the last one ended, so a slow Twitch lowers it (50 checks at 10 s over 4 workers is about 125 s, so roughly 16 a minute). Give both numbers.
- D4 or D5: say that storing a new grant clears the refresh lease and the validation claim of the grant it replaces.
- D2 lists the types as "text". The wire values are `string`, `integer`, `boolean` and `timestamp`.
