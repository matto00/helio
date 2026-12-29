## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `31bec388c005293e7d2dffdd3d75b13a10419247`, base `b77e9a699` (resolved live with `resolve-review-base.sh`).

I read all of the changed main code (backend, frontend, MCP, deploy files), the new specs and the records. I also ran my own probe over real HTTP against the lane backend at `LOG_LEVEL=DEBUG`,
with only `.invalid` hosts. Evidence folder (E): `/home/matt/Development/helio/.concertino/runs/HEL-2275/evidence/skeptic-final-1/` (`probe.cjs`, `probe.txt`, `ui.cjs`, `sheet-*.png`).

### What I verified (with evidence)

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| Consent, then a REST source reads; the token renews unnoticed | `ConnectorSignInApiSpec` "read with the owner's token", `ConnectorSignInReadSpec` "renew a revoked access token after one 401", `AuthorizationCodeTokensSpec`: real sockets and database. The running app cannot show a completed exchange, because the egress guard blocks a loopback provider; `design.md` says so. |
| A revoked grant says "sign in again", in runs too | `everySurfaceSays`: create, preview, refresh, test, dry run, manual run, scheduled run |
| Secret and tokens in no response, log or error; a changed address needs them again | See "Where secrets can be written" and "The agent path" |
| https only, token URL through the guarded client | `SignInFieldRules.url`, `ConnectorSignInService.navigable`, `OAuthTokenClient.send`. Probe: `169.254.169.254`, `localhost`, `10.0.0.1` and `[::1]` as token URL each gave `400` |
| Local fakes only | Specs use `FakeOAuthServers` on loopback |

**Login fixation, both directions.** `consumeState` matches state, user and expiry in one `DELETE ... RETURNING`, in that user's row-level context. The user comes from `sessionRedirectIdentity`, which reads the cookie only.
Probe: another user's browser gave `invalid_state`, no session `signed_out`, an access token without a cookie `signed_out`; the state row was still there after all three.

**State reuse.** Probe: 8 callbacks at once with one state gave 1 `unavailable` (the token URL does not resolve) and 7 `invalid_state`. A state issued before a new secret was stored gave `invalid_state`.
The binding is compared before the exchange and again on the locked row before the store. Two different good states at once are serialised by the Connector row lock, and the loser's tokens are deleted.

**Two providers mixed up.** One redirect address serves every Connector, so a hostile provider can send another provider's code to its own token URL. The code is useless there without that client's secret, which is
required. The three origins are shown before the browser leaves. The design states this limit; I agree with it.
Client ID and scope cannot add parameters: probe with `a+b&state=evil;redirect_uri=x y%` came back as one value.

**Where secrets can be written.** Read: `toString` of every type that holds one, `OAuthTokenMessages`, the statements that carry a state or verifier (plain JDBC), the redaction list, audit writes (none in these paths), MCP texts.
Probe: secret, codes, 3 states, 3 verifiers and the completion token were searched for in the DEBUG log (8.8 MB, 22,315 DEBUG lines, Slick's statement and parameter loggers active, and the Connector's id found as a control) and in
all 269 text, JSON and bytea columns after the states were spent. No hit in either. The search in the columns had no separate positive control.

**Guarded client and the access token.** `exchange` and `refresh` use the same path as client credentials: resolved and pinned address, guard, 8 s, 64 KB, a redirect is a refusal. The access token goes only into the request that
`composeRequest` builds on the base URL. `joinUrl` always puts a slash between base and endpoint, so an endpoint cannot change the host.

**The agent path.** Probe with a real access token: start `403 SESSION_REQUIRED`; `PATCH` to another authorization origin `403`; re-key to another base URL `403`; start on a pending Connector refused. The lookup shows three origins, the client ID
and the redirect address, and the page shows them above the secret field. After an address change the grant, states and token rows go in the re-key's transaction (`endedByRekey`).
An agent may replace the secret for addresses on the same origins with one it knows; the stored one is deleted, not sent. That gives it no token.

**Renewal across two instances and a lost reply.** The claim is one conditional update on the generation. No connection is held during the call. Store and end are both conditional on the generation, on the locked grant.
Lock order is Connector, then grant, everywhere, so I see no deadlock. A lost reply leads to one more request and then "sign in again", never a loop.

**401 rules.** Cases 0 to 5 match the code. Two reads refused together: one expires the token, the other finds the renewal owed. At most one renewal in 10 minutes; a late refusal cannot land on a newer token.

**Merge with HEL-2266.** No Google Sheets, Twitch, `SourceReadLimits`, `SourceReadRefusal` or `RestRowShape` file differs from `origin/main`. In `RestSignInRepeat` the `oauth2` case keeps main's condition and `Reconnect` text and is never repeated.

**V177 beside an old version.** Two new tables only; explicit grants; row-level security enabled and forced. An old instance sends no auth header for the unknown type. What an old instance can still do is in the design's risks. V177 is not on `origin/main` (latest V176).

**Gates.** I read the records for code key `47bcf2ba`: all exit 0. Jest 1,445 + 14,309 passed; 8 backend shards, 16,856 passed, 0 failed, 27 canceled; browser specs 1 + 12 passed. The log hashes I compared match.
My spot check through the gate runner (`skeptic-spot`): `AuthorizationCodeTokensSpec`, `V177ConnectorSignInNonSuperuserSpec`, `ConnectorSignInReadSpec`: 36 passed, 0 failed.

**Interface.** Running app, light and dark, 1280 and 390 px: list with chip and return message, create form, edit dialog (not signed in, signed in, refused), change dialog, completion page (E, `sheet-*.png`). Signed-in and refused grants were written by hand.
Tokens and shared parts are used, both themes match, nothing overflows, no console error. It fits its sibling dialogs. The "Copy failed" text in the pictures is the headless browser's missing clipboard permission.

**Test rules.** No new browser test, no theme or size loops; proof sits in backend and jest tests.

### Verdict: CONFIRM

### Non-blocking notes

- `AuthorizationCodeRules.noReservedParameter`: a name with a space in front (`?+state=x`) is accepted. Some servers trim it. Helio's own parameters come later and the address is the owner's own, so I see no gain for an attacker; trimming the name before the comparison would close it.
- The edit dialog does not show the redirect address. A person who lost it, or whose Connector an agent prepared, finds it only on the create form or the completion page. It would help beside "Sign in".
- `AuthDirectives.sessionRedirectIdentity` logs a failed session lookup as "on the Google Sheets callback", now also for this callback.
- "Sign in" in the edit dialog leaves the page, so an unsaved name typed there is lost.
