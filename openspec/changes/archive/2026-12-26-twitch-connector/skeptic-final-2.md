## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed `a87b89ddca3ec23e5f1e22d9647c0f3c746dceaf` against `3e0b46921`, resolved live and still the head of origin/main after a fetch at the
end of the review. The highest migration on origin/main is V170; the other open PRs that add one hold V172 to V175.

### The two questions

1. **Is the feature right behind its flag?** Yes.
2. **Is everything that runs for all users with the flag off still safe after the merge?** Yes.

The code is ready to merge. The PR body is out of date and must be corrected first (see "PR body").

### What I verified (with evidence)

Evidence is under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/skf2/`, called `E/` below.

**1. Production's database shape (not tried before).** The Twitch test fixture migrates as a superuser and runs the app as a separate role. I
changed it, in a throwaway worktree, to what production has: one non-superuser role that owns the tables, runs Flyway and is the app role, with
row-level security forced on it.

- V171 went onto a V170 database holding 2,000 sources of all 11 kinds: 32 to 55 ms, no row changed, `twitch` accepted, an unknown kind still
  refused (`E/ProdShape.scala.txt`, `E/probe1.txt`).
- The 9 Twitch suites that use the fixture pass in that shape, as do the actor and V171 specs. The first run had 101 passes and 2 failures. Both failures were wrong expectations in my own probe
  (a 300 s state lifetime, and a create body without `credential`); corrected, my probe passes 7 of 7 (`E/probe3.txt`).

**2. My own probes (`E/SkepticProbeSpec.scala.txt`)**

| Probe | Result |
| --- | --- |
| Master key rotated with the real re-wrap code | both token rows re-wrapped; reads and a refresh go on under the new key |
| Master key missing | `503` "unavailable", grant kept, no refresh sent, disconnect still removes both rows |
| A Sheets state given to the Twitch callback, or used by another user | refused, and the state is not spent; then works once for its owner; expired ones are pruned |
| A REST Connector with provider or brand `twitch` | `400` |
| A Connector naming the Twitch token row's id | the id is not linked; no `connectors` row points at the token |
| Flag turned off after a run | saved Output reads the same; a new run says "turned off"; the background pass claims 0; nothing sent to Twitch |
| Error texts that nearly match a Twitch message | not classed as busy or as a limit |

**3. HEL-2274's credential rules and the `twitch:*` rows.** I read every write in `ConnectorAddressWrites` and `ConnectorCredentialRetirement`: each
one works on the credential id stored on the locked `connectors` row, never on a name or a user. No request field sets that id. The Twitch code deletes
only the ids on the user's grant. `SourceCredentialLinks` (source delete, tagged teardown) correctly leaves `twitch` out.

**4. The running app after the merge, no `TWITCH_*` setting, flag off (`E/ui.txt`)**

- It boots healthy. It ran past two background passes with no Twitch line in the log.
- `/me` says `twitchSource: false`; the brand list and the Add source tiles are the seven unflagged ones.
- Status, start, create, infer and test answer `403`, the callback `503`, disconnect `204`. Google Sheets routes answer as before.
- An existing `twitch` source still lists and opens; preview and refresh answer `422` "turned off"; a config edit answers `403`.
- `/home?twitch=...` and `/home?googleSheets=...` clear themselves with no message.

**5. Shared code, read line by line**

- `OAuthGrantStateStore`: same statements, lifetime and user binding as the Sheets original.
- `isLimitError` and `isBusyError`: whole texts, or the start of two Twitch-only sentences.
- Brand rule: unchanged for `rest_api` brands.
- Sheets frontend: same texts, storage key, record format, age limit and sign-out reset, so a record saved before the deploy still reads.

**6. The merge itself.** Outside `openspec/`, the branch's own edits since `690281079` are the `StorableJson` lines in `TwitchReplies` and the
HEL-2283 lines in docs/feature-flags.md.

**7. Gates**

- I ran 41 suites (all Google Sheets, feature-flag, brand, registry, credential, stored-JSON, read-limit and RLS-guard suites): 498 passed. The one
  failure was my probe expecting `kind: "twitch"` to be refused on a Connector (see the notes).
- Jest: 1,401 suites, 14,006 tests pass. Typecheck, schema drift, OpenSpec and migration-version checks pass.
- I did not repeat `sbt testFull` or e2e. I read the evaluator's ten shard logs for this commit: they add up to 16,018 passed, 0 failed, 0 aborted.

**8. Acceptance criteria.** All six hold; the tests named in skeptic-final-1.md pass again here, this time in production's role shape.

**9. UI.** Looked at in light at 1440 px and dark at 390 px: tile, connected form, source detail, and Add source with the flag off. The flag, brand and
grant answers were stubbed in the browser for the "on" views. The form uses the shared controls and tokens, matches its sibling forms, and does not
overflow. The only console errors were `429`s from my script using one user too fast. Shots: `E/shots/add-on-light-1440.png`, `add-on-dark-390.png`, `detail-off-light-1440.png`,
`add-off-light-1440.png`.

### PR body: correct before the merge

The code verdict does not depend on these, but the text is wrong or incomplete for this head.

1. **False:** "Full backend suite at fb7045a51: 15,868 passed ... Later commits touch only `openspec/`." Later commits changed
   `scripts/dev-data/selftest/seeds.mjs`, merged main and changed `TwitchReplies.scala`. Use this head's run: 16,018 passed, 0 failed, 26 canceled.
2. **Missing:** the merge of main `3e0b46921` (HEL-2274, HEL-2286, HEL-2268, HEL-2270) and what it changed here.
3. **Missing under "Before the flag goes on":** HEL-2283 (where to reconnect; Disconnect is hidden while the flag is off).
4. **Update:** the browser-test count (the evaluator's run on this head is 34) and the CI history, once this head's CI has run.

docs/feature-flags.md is accurate. HEL-2265 is in v0.10.7, so step 1 of its list is already met.

### Verdict: CONFIRM

### Non-blocking notes

- MINOR: docs/feature-flags.md is unclear on whether HEL-2272 must be fixed before users get the flag. "Know this first" gives it as a known limit;
  step 6 names it beside two conditions ("next to HEL-562 and HEL-2272"). Say which it is.
- MINOR, not a risk: `POST /api/connectors` accepts `kind: "twitch"` with the flag off, because it accepts every registered kind. Nothing reads such a
  Connector.
- Re-check V171 on origin/main right before the merge. V172 to V175 are waiting in other PRs and must land after it.

I removed my probe worktree, stopped my servers and deleted my throwaway user and source by exact id. `helio_hel2257` holds no Twitch grant or state.
