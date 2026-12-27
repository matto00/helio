## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD aa1568811afd71aeb07b6d20794e2ff0a86f6f2e; the change directory is untracked. `prior-reports.sh` answered `READY count=3`; all three reports were read in full. Everything below was read from source; nothing was run against a database.

### What I verified (with evidence)

- **D6 waiting rules: sound.** I walked the ordered rules through each outcome.
  - 200: the generation check passes and `last_validated_at` is fresh (rule 3 before rule 4), so the token is used.
  - 401: the statement that releases the claim also expires the token, so rule 2 sends every waiter to D5 before rule 4 can apply. A waiter whose lease claim misses because the generation moved gets the new token.
  - 401, then a refused refresh: rule 1 gives the reconnect message. 401, then an unavailable refresh: the grant is expired, so no longer due, and the next read refreshes it.
  - Timeout or 5xx: rule 4. A replaced grant: the result is dropped and the claim is released by id.
- **Descoping to HEL-2265: consistent, and the ruling is on record.** `.concertino/scratch/driver/overnight-queue-2026-12-17.md` line 554 ("Ruled OUT of the Twitch PR; filed HEL-2265 (High, Bug), NEXT FREE SLOT") and
  `.concertino/scratch/HEL-2265/linear-ticket.md` cover every delete path and a run that is still writing. D8, Risks, the proposal, C10 and tasks 5.12 and 6.1 all say the flag stays off until it is on main. No reference to the old task 3.6 is left.
- **HEL-562 is the account-deletion ticket:** confirmed in the same file, line 553, and in the HEL-2265 ticket text. `docs/user-reference-inventory.md` lines 5 and 113 cite HEL-1301, as D8 says.
- **Migration:** origin/main ends at V169 (fetched now). V170 on HEL-604's branch has V169's list plus `webhook`. V161 grants `SELECT, UPDATE ON users` to `helio_privileged`, so the tier join works.
- **Sheets claims:** `GoogleSheetsTokenProvider.refresh` calls Google before any lock. The routes check the flag first except on disconnect, and answer `503` without an app origin. Sheets has an MCP create tool (`helio-mcp/src/helioApi/googleSheets.ts`).
- **`PinnedExchange`:** `TeardownBound` is 5 s, and `resolve` and `apply` each take a limit. The 30 s lease and 60 s claim arithmetic holds.
- **Brand rule (`violations`): the narrowing is right.** `(None, true)` is refused today; the delta now also prohibits a provider on a brand of another kind.
- **Brand ORDER (D10, connector-brands delta): CONTRADICTION.** See change request 1.
- **U1 to U6:** nothing relies on one of them being settled one way.
- **Checks:** `check-openspec-hygiene.mjs` exits 0. `openspec validate` exits 0; with `--strict` it exits 1, and the only warning printed is about the position of task 5.12.

### Stated selection criterion

For the source kind: "Twitch cannot be one, because an offline channel must read as one row and every dataset has a schema that does not depend on the reply."
For the refresh lock: "Rejected: `SELECT ... FOR UPDATE` around the call (holds a pool connection for seconds) and an in-process lock (two instances)."

### Prior change requests

skeptic-design-1.md #1: "**Deleting a user does not cascade to pipelines, snapshots or history; the database refuses it.**"

- "Correct D8: what cascades from `users` (grant, states, credentials, sources), what blocks, and that Helio has no account deletion today (HEL-1301)." — RESOLVED (D8 "Deleting the Helio account").
- "Rewrite the requirement, scenario and task 5.10 so they are true and testable. ... The spec must name that order." — RESOLVED (two guarantees; the scenario names the order; the second is true and tested once HEL-2265 is merged in, task 5.12).
- "Do not change the `NO ACTION` keys in V171 to make the scenario pass; that is HEL-1301's design." — RESOLVED (D8: "This change does not alter those keys").
- "The driver ruling (...) rests on the same false premise. Tell the driver." — RESOLVED (the driver's queue file, line 553, records it).

skeptic-design-1.md #2: "**A validation claim can expire while its grant is still queued, so two instances can validate one token twice.**"

- "State that limit, and make the claim outlast the worst-case pass (...), with the arithmetic shown." — RESOLVED (D6, first bullet).
- "Give the claim an id, as the refresh lease has. Write a result (...) only if the claim and the token generation are still the ones the check started from." — RESOLVED (D3; D6, second bullet).
- "Extend test 5.5: a slow fake, two instances, a full batch, and exactly one validation per token." — RESOLVED (task 5.5).

skeptic-design-1.md #3: "**What a read does after a failed validation is unclear, and one reading blocks reads for up to a minute.**"

- "say which column change ends the wait on success, and that a finished check releases its claim whatever the outcome (or that waiters fail at once)." — RESOLVED (D6, rules 1 to 6).
- "Add a test for a read right after a failed validation." — RESOLVED (task 5.5).

skeptic-design-1.md #4: "**Background checks while the flag is off are undefined.**" ... "Required: pick one in D6 and the spec, give the reason, and cover it in 5.5 or 5.9." — RESOLVED (D6 "Who is checked"; scenario "Flag off for the owner"; task 5.5).

skeptic-design-1.md #5: "**V171 needs an explicit grant to `helio_privileged` for the validation claim.**" ... "Required: add the GRANT (SELECT and UPDATE on `twitch_grants`) to D3 and task 2.1, and have the non-superuser spec run the claim as `helio_privileged`
with the default privileges removed." — RESOLVED (D3, task 2.1).

skeptic-design-2.md #1: "**Deleting a pipeline does not delete its `node_snapshots` rows, so saved follower names outlive the pipeline and the user.**"

- "**(a), recommended:** plan the deletion. In `PipelineWriteOps.delete`, delete the pipeline's `node_snapshots` rows in the same transaction" — RESOLVED: no longer applies here. The work moved to HEL-2265 by the driver ruling above, and the flag stays off until it lands.
- "Say what happens when a run is still writing ... State the guard or lock that stops this, or name the gap." — RESOLVED: moved with it (HEL-2265, "Wanted", second bullet).
- "Add a design line, a task and a test that goes red on main today." — RESOLVED: the fix and its red test are HEL-2265's; the Twitch side is D8 and task 5.12.
- "It applies to every kind of source, so record it in the proposal and tell the driver." — RESOLVED (proposal Non-goals; the driver filed the ticket).
- "**(b):** if the driver rules (a) out of scope, correct D8, the requirement, the scenario, task 5.10 and the form text to say that the last run's rows remain after the pipeline is deleted, and raise that to the driver" — RESOLVED by a stronger answer: the texts are
  false only while HEL-2265 is missing, and in that time the flag is off, so nobody sees the form or can store a Twitch row. D8 says so, and this change waits for HEL-2265 before the second guarantee is tested.
- "Say that no existing orphans need cleaning for Twitch (no Twitch row exists yet), so no data migration joins V171." — RESOLVED: still true, and the general cleanup is HEL-2265's.

skeptic-design-2.md #2: "**The planned brand entry is rejected by the brand invariant.**"

- "Decide it in D10. ... The rule must still reject a `rest_api` `oauth2` brand with no provider." — RESOLVED (D10, delta).
- "Add it to the delta and to task 3.5, with a test for both sides." — RESOLVED.
- "`ConnectorBrandRegistrySpec` takes `ConnectorBrandRegistry.all.last` as its Sheets brand. ... Plan to select Sheets by id there, and say that C6 (\"Sheets specs unedited\") does not cover this file, or place `twitch` before `google_sheets`." — UNRESOLVED. The first option was
  chosen, and it does not work: the same spec has an order rule that selecting by id cannot satisfy, and a spec that C6 does cover also breaks. Rounds 2 and 3 missed both. See change request 1.
- "The comment on `ConnectorAuthType.OAuth2` (...) and the same line in the connectors README need updating." — RESOLVED (D10).

skeptic-design-3.md #1: "**A read that waits on a validation fails as \"unavailable\" when Twitch answers 401, although the token is about to be refreshed successfully.**"

- "make the 401 visible in the same statement that releases the claim. ... State the order of the waiter's rules." — RESOLVED (D6, second bullet and rules 1 to 6).
- "say what the background does next: a grant whose refresh then fails as \"unavailable\" is no longer due" — RESOLVED (D6 "Outcomes").
- "Test in 5.5: several reads on two instances wait on one validation that answers 401 ... The same with a refused refresh token ... Limit \"a waiting read fails with the check it waited for\" to timeouts, 5xx and other non-401 answers." — RESOLVED (task 5.5).

### Criterion drift

Unchanged. Both criteria read as rounds 1 to 3 recorded them.

### Verdict: REFUTE

One narrow defect. Moving one list entry fixes it.

### Change Requests

1. **"The brand list SHALL end with `twitch`" cannot be built within the plan's own rules. Place `twitch` directly before `google_sheets` instead.** D10 says the only effect is that `ConnectorBrandRegistrySpec` "takes Sheets as the last brand in three places and will select it by id". That is not all:
   - **An order rule in that spec.** Lines 30-32: "Generic brands (id = kind) all come before any other brand". `google_sheets` has kind `rest_api`; `twitch` has id = kind. After `google_sheets`, `twitch` breaks the rule, and selecting Sheets by id does
     not help. The registry's comment says the same ("after every generic brand"). `gcs` and `s3` are before Sheets, and HEL-604 puts `webhook` there too.
   - **A Sheets spec that C6 protects.** `api/routes/googlesheets/FeatureFlagSheetsRoutesSpec` lines 79-82: "offer the Sheets brand, last", with `brandIds(allRoutes, sessionA).last shouldBe "google_sheets"`. `allRoutes` turns every flag on (`FeatureFlagTestSupport.sheets`), and it must include
     `twitchSource`, because `FeatureFlagSeamSpec` line 81 compares the same routes with the full `brands.json`. C6 forbids editing that spec, so the executor could not satisfy both C6 and the delta.
   - No reason for the last place is given, and nothing in the ticket asks for it.
   - Required: in D10, the connector-brands delta and task 3.5, put `twitch` after the last kind brand (`webhook` once HEL-604 lands, `s3` until then) and directly before `google_sheets`. Then no `last` assertion or order rule changes, and "Sheets selected by id" and the
     C6 exception for `ConnectorBrandRegistrySpec` can go; that spec only gains a row in its list of kind brands. If the last place is kept on purpose, give the reason and name both specs, the order rule and the C6 exception for each.
   - In either case C6 needs one stated exception: the exact flag maps in `FeatureFlagSheetsRoutesSpec` (`featuresOf(...) shouldBe Map(...)`) must gain `twitchSource`, as task 3.5 already implies and as HEL-604 did for `webhookSource`.

### Non-blocking notes

- Task 5.12 is under section 6. It is the only warning `openspec validate --strict` prints, and strict mode exits 1 because of it. Move it to section 5.
- D3 "The state store is shared: one class that takes the table name": `GoogleSheetsGrantFixture` and `GoogleSheetsStatePredicateSpec` call `new GoogleSheetsGrantStateRepository(ctx)(ec)`. Keep a thin class of that name and constructor, or C6 breaks there too.
- D8 names pipelines and Outputs as what blocks a user delete. Dashboards, panels and alert rows block it as well (docs/user-reference-inventory.md). The second guarantee's test user must own none of these, or delete them too.
- D6 rule 4: say that a claim replaced by another reader's claim id also counts as "the claim this read saw is cleared", or that the read then waits on the new one. Both are bounded.
