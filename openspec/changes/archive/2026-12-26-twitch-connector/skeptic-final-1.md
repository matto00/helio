## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `656c2b09957359a64ef0c841a47f20780e64ebcf` against `92dcc42bf`, resolved live and still the head of origin/main after a fetch at the
end of the review. The highest migration on origin/main is V170.

### The two questions

1. **Is the feature right behind its flag?** Yes.
2. **Is everything that runs for all users with the flag off still safe?** Yes.

### What I verified (with evidence)

**All users, flag off (the release question)**

- **Start-up:** I started the backend on `helio_hel2257` with no `TWITCH_*` setting. It booted healthy, and the log had no Twitch or flag line.
- **Closed routes:** for a free user the brand list held only the seven unflagged brands. Status, start, create, infer and test answered
  `403 FEATURE_OFF`. The callback answered `503`, an inline pipeline root `400`, and disconnect `204`.
- **An existing source while off:** I inserted a `twitch` source by SQL. It still listed, renamed, joined a pipeline and deleted. Preview, refresh
  and sample answered `422` "Twitch is turned off for this account"; a config edit answered `403`.
- **V171:** additive, V170's list plus `twitch`. `V171TwitchGrantNonSuperuserSpec` applies it as a non-superuser with default privileges removed.
  With the `GRANT` line deleted, two of its tests fail.
- **Shared state store (Google Sheets):** against the running backend at `LOG_LEVEL=DEBUG`, Sheets and Twitch behaved the same: a declined consent
  spent the state, reuse gave `invalid_state`, no session gave `signed_out`, and no row was left. No log line held either verifier, while Slick's
  statement lines for both tables were present. Forced insert failures, on both tables, printed no row values.
- **`isLimitError` and `isBusyError`:** they match whole texts, or the start of two Twitch-only sentences, so no other source's error changes
  class. With the `isBusyError` part removed, the two `503` tests fail.
- **Brand rule:** the provider rule still holds for `rest_api` brands, and both sides are tested.
- **Sheets frontend:** I compared the four original files with the extracted ones. Texts, focus handling, record format, age limit, ownership and
  sign-out reset are the same. Only the Sheets backend's flag map changed among its specs.
- **Background actor:** the first pass is armed at 60 s. With no settings or no tier on, a pass returns before any query. A failed pass arms the next.

**The feature: my own probe spec (7 of 7 pass; real routes, non-bypass role, local fake)**

| Probe | Result |
| --- | --- |
| A validation holder dies; 5 reads wait | one new check, all 200 |
| Disconnect during a validation | "not connected", no grant or credential left |
| Disconnect while 6 reads wait on a refresh | one refresh, all "not connected", old and new access tokens revoked |
| Another account connected during a refresh | the new grant is intact; the old source is refused, naming its channel |
| Flag off with the credential rows gone | "turned off", nothing sent |
| Another user's source; the owner's tier dropped to free | 404; "turned off", nothing sent |
| DEBUG log with stack traces and MDC over connect, validate, refresh, a second 401 and store failures | 4,831 lines, none of the 9 tokens, code, secret or verifier |

**Gates I ran**

- 41 suites, 503 tests, 0 failed: every Twitch, Google Sheets and feature-flag suite, the RLS guard, the brand and connector registries, and my probe.
- Four mutations, all caught (6 failures): pinned-account check, V171 `GRANT`, `isUpstream`, and the user predicate of the state store.
- Jest for the touched areas: 37 suites, 344 tests pass. Typecheck, lint, schema drift and OpenSpec checks pass.
- I did not repeat the full backend and e2e runs. I rely on evaluation-3's figures for `fb7045a51`; the one commit after it touches only the
  change directory.

**Acceptance criteria**

| Criterion | Evidence |
| --- | --- |
| Connect, pick, rows with a correct schema | `TwitchConnectSpec`, `TwitchSourceSpec` (live, offline, zero followers, 100 cap) |
| Expired token unseen; revoked says reconnect | `TwitchRefreshSpec`; `TwitchMessageSurfaceSpec` on every surface, `errorLog` included |
| Tokens never appear | `TwitchTokenLeakSpec`, and my two DEBUG probes |
| 429 bounded, then plain words | `TwitchSourceSpec` (short, long, no reset) |
| Flag off: no tile, create or read; data kept | the running app above, and `TwitchMessageSurfaceSpec` |
| Local fake only | the fixture fails a suite on any host other than 127.0.0.1; I blocked twitch.tv in the browser and completed no consent |

**UI, looked at beside the Google Sheets form.** Light and dark, 1440 and 390 px: disconnected, connected, dataset list, reconnect, created but
unread, list, detail and the real landing. The form uses the shared panel, field, select, banner and buttons, and tokens only. It has the
spacing and hierarchy of its siblings, no horizontal overflow, and no one-off controls. The only console errors were `429`s from my script
using one user too fast. The privacy note is long but true and complete: other people's names, who sees them, what stays and what removes it.

Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-2257/evidence/.concertino/scratch/HEL-2257/skf/shots/`:
`1-disconnected-light-1440.png`, `3-connected-followers-dark-1440.png`, `1b-disconnected-bottom-light-390.png`, `5-unread-dark-390.png`.

### Verdict: CONFIRM

### Non-blocking notes

- MINOR: a user told to "reconnect your Twitch account" on an existing source has to go through Add source, then Twitch. The source page has no
  button and the message does not say where. Worth fixing before the flag goes on for users. Google Sheets has the same shape.
- MINOR: with the flag off, disconnect works through the API only, because the tile that holds the button is hidden.
- MINOR, not from this change: `GET /api/connectors/<not a UUID>` answers `500`.
- Known and documented: a process that dies during a validation makes reads needing that check fail for up to 60 s, then it recovers.
- Re-check V171 on origin/main right before the merge (C4).

I removed my probe worktree, stopped my servers and deleted my throwaway user by exact id.
