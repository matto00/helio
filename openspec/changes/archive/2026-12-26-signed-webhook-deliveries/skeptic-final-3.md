## Skeptic Report — final gate (round 3, skeptic-final-3.md)

The batch of HEL-2271, HEL-2263 and HEL-2272. Reviewed commit: `cdce2fcaa024e31f68e3dfb44cf953eb9489943d`, base `0c5db38ae` (resolved live, and still
`origin/main` after a fetch at the end). Main ends at V172, so V173 and V174 are free and in order.

The app ran on 7703/10610 with `webhookSource=owner` and the lane database. Requests were signed by my own code. Evidence is under
`/home/matt/Development/helio/.concertino/runs/HEL-2271/evidence/.concertino/scratch/HEL-2271/skeptic-final3/`.

### What I verified (with evidence)

#### Reuse of the recorded runs: it holds

- `git diff e9aad0abc HEAD` is `frontend/package.json`, its lock file and `helio-mcp/package-lock.json`. No backend test or build file reads a lock file.
  So the backend run on `e9aad0abc` describes this commit.
- I read the 12 shard logs: 16,516 tests passed, 0 failed, 0 aborted. The suites that carry the criteria below each ran in one shard.
- Lint, type check, format, build, Jest (14,128 frontend tests) and the 33 browser tests were run again on this commit after the package updates.
- The records of backend shards 0 to 3 hold no log hash (the runner did not write one yet). For those I rely on the logs alone. Shards 4 to 11 match.
- My own small runs pass: `check:ci-sbt-guard`, the shard selftest (31 cases), `check:openspec`, `check:migration-versions`, `check:schemas`.
  I did not run a backend, Jest or repository browser suite again.

#### HEL-2271 (signed webhooks)

| Requirement | Result |
| --- | --- |
| 1 GitHub and Stripe connect | met. Stripe through the page (paste, save, signed delivery stored); GitHub's secret made on the page, and deliveries signed with a GitHub secret stored |
| 2 raw body, constant time, one `401` | met. Seven targets (both modes, the other service, a token source, an unknown id, `%00`, a word) gave one identical answer in each of six cases: wrong signature, `415`, `413`, malformed header, broken JSON, ping. One HMAC always runs, and `MessageDigest.isEqual` compares every digest |
| 3 secret encrypted, never shown again | met. The only response field that can hold it is the 201 for a secret Helio made. The backend log of this session holds no secret |
| 4 old Stripe time, replays stated | met. The check is before the body is read; the connectors README states replays for both modes, and my replays behaved as it says |
| 5 ping | met by the code and its suites. An unverified ping is the `401` |
| 6 source page | met. Looked at both services and the form in both themes at 1280 and 390 px: no horizontal overflow, the chosen option is visible, no console error |
| 7 token webhooks, flag | met. A token delivery with a bad signature header added is `200`. No tier default changed |
| 8 one entry per later service | met. The ingest path names no service |

**The amendments, judged as design.** I accept D4a, both exit tables and "Merge with HEL-606".

- The tables match the code. The source limit is counted once, before the byte cap, the ping and the wait. `handOver` releases the unverified hold before
  `webhookPlan`, the first statement. A reader cannot reserve after release.
- The credential is checked again under the source lock on every try, and a refusing try rolls back.
- The stated residuals are honest: GitHub made to send 6,000 requests a minute from one address, and four owners at their byte cap.

**What a stranger can take.** Eight stalled bodies from one address: four got `408`, four `503`. During the stall another signed delivery from that address got
`503` and a token delivery `200`. Afterwards deliveries were stored again. A stranger only blocks their own network's slots.

**What one hostile owner can take** (`probe.txt`). 18 parallel senders pushed verified 1.8 MB bodies with changing columns to six `incremental` sources: 173
stored, 2,622 `429`, 7 `503`. All 28 deliveries of a second owner from the same address were stored, 147 ms at most, and their page call took at most 330 ms.
In `replace` mode a source holds one delivery, so the owner can take less. One owner's secret opens no other source, and another
owner gets `404` on the secret and status routes.

#### HEL-2263 (CI groups)

| Requirement | Result |
| --- | --- |
| OWNER: 17 browser groups, six backend groups | met: lists and `max-parallel` agree, both specs say the same |
| AC1 backend weights, even split | met: my own packing of the table gives six groups of 913 to 914 s, 0.1% over the mean |
| AC2 every browser spec has a weight, cautious default | met: 17 legs of 1454 to 1456 s, nothing defaulted |
| AC3, AC4 one place for the count, with checks | met |
| AC5 record extended | met |
| five main runs after the change | still to come, as the ticket says. The first full run on six groups is also still to come |

HEL-2294's rule reads the jobs from `ci.yml`, so it follows the new counts. This PR changes `.github/` and `scripts/`, so rule R7 makes its merge a full run
on main.

#### HEL-2272 (saved rows)

| Requirement | Result |
| --- | --- |
| 1 deletes remove unreadable rows, same transaction | met: a deferred trigger owned by `helio_privileged`. No row in the lane database sat on a node without an Output after my runs |
| 2 a run cannot bring them back | met: deletes take `FOR UPDATE`, both writers read the Outputs after `FOR KEY SHARE`, and a guard spec keeps other writers out |
| 3 rows still read are kept | met by the specs, a save that replaces the node's only Output included |
| 4 non-superuser role | met |
| OWNER: Undo shows "not run yet" | met in the running app: 0 items, `materialized: false`, and "No saved data yet. Save & run to populate it." |

#### Effects between the tickets and with main

- **Locks.** A source delete and a teardown lock the source, panels and pipelines, then delete the secret, then the source. The secret's rows come after
  every definition lock. A delivery holds the source and the link row, never the credential row. No cycle there.
- **Delete paths.** Two production paths delete a source, and both remove the secret first. After ten parallel source deletes and a user delete, no
  encrypted secret was left.
- **HEL-2283** adds no path that deletes an Output or a source.
- Backend log of the whole session: 0 ERROR lines, 0 deadlocks.

**Test rules.** No new browser file since the rules came into force.

One of my own browser runs stopped at the 390 px dark page. I repeated it: my script had used up its user's 120 requests a minute (`429`). With a fresh user the
page is right.

### Verdict: CONFIRM

All three tickets can stay in the batch.

### Non-blocking notes

1. **HEL-2271, MINOR, small fix.** The deadlock that evaluation 5 suspected is possible. With the two statement orders in two `psql` sessions, with pauses, Postgres ended
   the reset with `deadlock detected`. The reset deletes tokens and then secrets; a tagged teardown deletes secrets, and tokens go with the sources. It needs a
   reset and a teardown of the same account in the same instant, rolls back whole, and the reset link stays valid. Deleting the secrets first in
   `EmailLinkTokenRepository` removes this case. Two secrets deleted in a different order by each side could still meet, so locking the account's sources first
   would be the complete fix.
2. **PR text (small).** It must describe the three tickets at this commit before the merge, as evaluation 5 says.
3. **HEL-2263.** The requirement of five profiled main runs stays open after the merge. Someone must own it.
4. Before the merge, check again that V173 and V174 are free on `origin/main`.
