## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `d832c14beb970656b94b7a22c3fe48d1cf4d6cba`, base `b77e9a699` (resolved live; still the tip of `origin/main`).

### What I verified (with evidence)

**No product code differs from what round 1 confirmed.** `git diff 31bec388c HEAD -- . ':!openspec/'` is one file, `scripts/dev-data/selftest/seeds.mjs`, 17 added lines. Under `openspec/` the change folder moved to the archive
unchanged, except a rewritten `changed-files.md` and round 1's report, and the main specs were synced. I still read the main backend code again (routes, service, token source, repository, removal, rules, V177) against the specs.

**The fix.** The two seeds use the seeded Connector and two token rows of their own, so the real foreign keys take part. The self-test finds the tables with an owner column in the database itself, needs a row in each,
deletes one of two users, and expects none of that user's rows and all of the other's. No assertion was changed. Recorded run on this commit's code (key `c41e5c70`, which I recomputed): 114 passed, 0 failed.
All 36 records with that key are exit 0 and match their hashes.

**Archived specs against the code.**

- Every line of the eight deltas is in the main specs.
- Checked against the code: the 5-minute state, the single-use delete for one user, the binding, PKCE S256, the 10-minute rule, the kept old refresh token, the fixed texts, `needsSignIn` in the workspace context and MCP entries, the two sign-in types in connector management, the
  completion page's three origins, and `key_pair` and the new type in the auth vocabulary.
- The new spec's purpose is a real one, in the style of `rest-oauth2-client-credentials`.
- One small gap: see the first note.

**Owner's answers.** No switch exists. `HELIO_API_URL` is in `cd-backend.yml` and `deploy-backend.sh` with the same value, and gives `https://api.helioapp.dev/api/connectors/oauth/callback`. An access token gets `403` from start, the callback reads
the session cookie only, and the agent's request cannot hold the secret.

**PR text (#1621).** True against the evidence. The eight backend shard logs add up to 16,856 passed, 0 failed, 27 canceled; five browser spec files, 13 tests, passed. It says that nothing was tested against a real provider, calls
`HELIO_API_URL` an address and not a secret that is set in both deploy files, and says nothing about a weakness in released code. No session link in the PR or the commits.

**My own check: does the page show the origin that a browser really opens?** A person trusts the origins on the completion page, and an agent may have chosen the URL. The server derives them with Java's and Pekko's URL parsers,
and the browser uses its own. I ran 827 awkward authorization URLs (backslashes, encoded separators, odd IP forms, look-alike letters, every character 0 to 255 inside and at the end of the host) through the same two
parsers with the rules of `SignInFieldRules.url` and `SecretDestination.printableOrigin`, and compared with the WHATWG parser in Node. The rules were copied into the probe, not called.
Result: 577 refused, 242 the same, 8 different. None of the 8 leads to another named host: six are other spellings of an IP address, one is port 0, and one is a host that a browser refuses.
Files: `/home/matt/Development/helio/.concertino/runs/HEL-2275/evidence/skeptic-final-2/` (`diff.cjs`, `Diff.java`, `urls.json`, `diff.txt`).

**CI.** On `84c9b8171` everything passed except `frontend` (the missing seeds); `backend (1)` was still running when I looked. This commit is not pushed, so it has no CI run yet. The merge needs that run green.

I did not repeat the running-app checks or the recorded suites. No interface file changed since round 1.

### Verdict: CONFIRM

Ready to merge once CI is green on this commit.

### Non-blocking notes

- `rest-oauth2-authorization-code` says the callback answers every outcome with a redirect. On a server without `HELIO_API_URL` or `HELIO_APP_URL` it answers `503`, because it has no page to go to. The API contract skill says so; the spec could too.
- Round 1's four notes still stand. None blocks.
