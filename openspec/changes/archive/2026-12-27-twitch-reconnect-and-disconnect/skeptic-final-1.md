## Skeptic Report — final gate (round 0, skeptic-final-1.md)

Head reviewed: ed5594dec8d94b7bcfc03bc8763d1f30fbda2e8e. Base resolved live: 8c5e5b1c267dcdfaa2b130608f77cb998232343e.
My raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/.concertino/scratch/HEL-2283/sk-probe/`
(`out.txt`, the probe `sk.spec.ts`, `jest.txt`, `shots/`).

### Does this change alter permissions?

**No.** That is my own finding from the code and from requests to the running backend, not the owner's ruling. Exactly what changes: with
`twitchSource` off, a signed-in user or their own unscoped access token now gets `200` with their own grant's status where they got
`403 FEATURE_OFF`. The same callers got the same data while the flag was on. The answer also has one new field, `broadcasterId` (the caller's own public Twitch channel id).

| Question | Code | Real request, flag off (user A connected, user B not) |
| --- | --- | --- |
| Only the caller's own row? | `status(user.id)`, then `TwitchGrantRepository.find`: `WHERE user_id = <caller>` inside `withUserContext`; no request parameter is read | A: own login. B, by session and by token: `{"connected":false,"reconnectNeeded":false}`. B with `?userId=<A>&user_id=<A>`: the same |
| No token or secret? | The response type has six fields: connected, reconnectNeeded, login, scopes, connectedAt, broadcasterId. `find` selects ids and times, never token material | The body holds only those fields. It contains neither the credential row id, its key id nor the user id |
| Same authentication? | Still mounted under `authenticate` in `ApiRoutesTree`; that file and `AuthDirectives` are not in the diff. A scoped (hook) token is still confined to `/api/hooks` | Session `200`, access token `200`, no credential `401`, bad token `401` |
| Everything else still refused? | `whenOn` remains on start; the callback, create, infer, test, config edit and reads are untouched | By session and by token: start, create, infer, test, config edit `403 FEATURE_OFF`; preview, refresh and a dry run `422` with the off message |
| Disconnect still open, own row only? | Unchanged | B's DELETE leaves A's grant; A's session without the CSRF header `403`; no credential `401`; A's token `204`, and the grant is gone |

The callback answered `503` here because the e2e backend has no app origin. With an origin and the flag off, `TwitchConnectSpec` shows that it redirects to
`twitch=unavailable`, stores nothing and calls nobody.
Limit of the live check: the lane database role is a superuser, so row security was not exercised. The explicit `WHERE` did the scoping.

### What I verified (with evidence)

**AC 1, reconnect from the source, and the message names the place: met.**
- With the real backend I opened a source over a usable grant, turned the grant into "reconnect needed", and pressed Preview. The `422` text
  appeared and Reconnect Twitch appeared without a reload, in four theme and size combinations (`revoked-by-preview-*.png`).
- API texts read live: preview and dry run name "the source's page, under Sources"; both create refusals name Add source. All come from `TwitchMessages`.
- The way back: `parseSourcePage` accepts only a UUID and the record's own user, ignores any stored path and builds `/sources/<id>`. The callback redirect is unchanged. The
  saved `ev3-e2e.txt` shows the round trip and the declined case passing.
- A renamed channel with the same id shows nothing, and the empty notice takes no room (height 0, shift 0).
- The real start answer (`503`) shows "Twitch is not available yet." and focus stays in the notice.

**AC 2, disconnect whether or not the flag is on: met.**
- `TwitchAccountSection` does not gate on the flag. The section states the effect before the button is pressed.
- A double click opens the confirmation and does not confirm it. A failed DELETE keeps the button, shows the error and returns focus. A real DELETE then
  succeeded, and the source page offered Connect.
- Flag off in the browser with the row checked in the database: `ev3-e2e.txt` and the spec, which I read.

**AC 3, both themes at 1280 and 390 px: met.** I opened ten screenshots, five of my 20 and five of the saved ones. They cover each theme at each
width, but not every state in every combination. Tokens only, existing banner and button looks, aligned with sibling Settings rows, readable in
both themes. Horizontal overflow measured 0 on the source page in all four combinations. Console errors were only the statuses the probe caused, plus one
`401` I did not trace. No page errors, and the browser made no request to Twitch.

**Gates.**
- My run: jest for sources, settings and session, 132 suites, 1228 tests passed.
- Read in the evaluator's raw files at this head: Twitch, flags and protocols 540 passed; e2e 30 passed; lint, typecheck, format, tokens, schemas and OpenSpec clean.
- The committed red run shows 11 backend and 21 frontend failures before the code. The backend ones I read fail for the right reasons (`403` against
  `200`, old texts). Mutations 1 to 6 have saved output, which I did not open.
- Neither I nor the evaluator ran the full backend suite at this head.

### Verdict: CONFIRM

### Non-blocking notes

1. `AuthRefusal.scala:61` still says `TwitchSourceOff` is the refusal of a Twitch "connect, status, create, ...". Status is no longer refused:
   drop the word. One word in a comment, no behaviour; worth doing if the branch gets another commit.
2. Settings says "You can reconnect on the page of a Twitch source." to a user with the flag on and a revoked grant. If they have deleted all their Twitch
   sources there is no such page; Add source is then the place. Rare, and no harm done.

### Servers

I started and stopped, with `stop-servers.sh` (recorded and listener PIDs): backends 1331244, 1335345 (listener 1335919) and 1337980 (listener 1338242), frontend
1336348 (listener 1336371). None of these PIDs remain and both ports are free. I started no separate sbt server. The probe's throwaway users were deleted.
