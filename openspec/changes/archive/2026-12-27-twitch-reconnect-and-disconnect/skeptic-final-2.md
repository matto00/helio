## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Head reviewed: 99141a91ea9b49e03a242b34d9b711280fcf7194. Base resolved live: 8c5e5b1c267dcdfaa2b130608f77cb998232343e (the same base as for ed5594dec).
My logs: `/home/matt/Development/helio/.concertino/runs/HEL-2283/gate-records/`.

### Is the rest unchanged since ed5594dec?

**Yes.** `git diff ed5594dec 571491712 -- . ':!openspec'` is empty, so the squash and archive changed no code. 99141a91e changes six code files:

| File | Change |
| --- | --- |
| `AuthRefusal.scala` | one word in a comment (my predecessor's note 1); it now matches the routes |
| `TwitchAccountSection.tsx` and its test, `hel2283` spec | the reconnect line gains ", or in Add source" (note 2) |
| `hel1774-modal-scroll-shell.spec.ts`, `-settings.spec.ts` | `mfa-enroll` moves to its own group |

Outside the code, the main specs hold every requirement of the two deltas, and design D5 carries the new line.

### Is moving the case to its own group honest?

**Yes.** It is the guard's documented structure ("one spec file per modal group ... each test registers its own user"), not a way round the budget.

- Nothing under `e2e/support/` is in the diff: the target stays 90, the limit 120, and every measurement and assertion is the same.
- No cover is lost. The 22 cases in `cases.ts` are each listed in exactly one group file (my count). `scroll-after.txt` holds `mfa-enroll` six times natural
  and six times injected: three sizes, two themes.
- The injected check still discriminates: the modal's body grows to 2074 px inside a 657 px box while the dialog stays at 718 px.
- The budget protects one test user from the 120 per minute limiter. "Shell" opens seven unrelated modals as one user, which is an artefact of the test. No
  real screen makes 92 requests. "Shell" was already at its limit: the driver's notes record 91 on main before this ticket.
- The product cost is real but small and stated in the design: one primary-key read per visit to Settings (two in development, under StrictMode).

| Group, 1280x800 | Before | After |
| --- | --- | --- |
| shell | 92, failed (CI and `scroll-before.txt`) | 75 |
| settings | part of shell | 29 (saved run and mine) |

The cost is six more sign-ups and seeds per CI run. My two took 7.7 s and 5.3 s including the measurement.

### Does the change alter permissions?

**No; I agree with the earlier finding**, after reading the route, the repository and the wiring myself.

- `GET /api/twitch/oauth` still needs a signed-in caller. It passes only `user.id` to `find`, which selects `WHERE user_id = <caller>` inside
  `withUserContext`. The route reads no request parameter.
- The answer has the caller's connection state, login, scopes, date and own public channel id. `find` selects no token, and the credential ids it reads are not in the answer.
- What changes is a feature flag's reach: a caller sees their own row where they got `403 FEATURE_OFF`. No one gains access to anyone else's data or a new action.
- `whenOn` stays on start, and the callback still checks the flag before it reads any state.
- `TwitchConnectSpec`, run by me at this head, passes "should never answer another user's grant" and "should still refuse start, and store nothing from a callback".

### CI: two other failures that my brief did not mention

Run 52156243328 on 571491712 failed three jobs, not one. I read the log.

| Job | Failure | Finding |
| --- | --- | --- |
| e2e (8) | modal scroll guard, 92 over 90, light and dark | caused by this change, fixed here |
| e2e (13) | `hel2269-run-while-stream-opens.spec.ts:107`: 0 of 6 streams within 5 s | not in the diff; 72 requests, so no budget problem |
| backend (3) | `SchemaHoldSpec.scala:302`: held charge read 0 | not in the diff |

The branch changes no dashboard, stream, pipeline-apply or schema-hold code, and main's CI passed on the base commit. Both tests passed once at this head when I ran
them. That does not prove they are flaky. They should be named in the PR, and the new head needs its own green CI before a merge.

### Runs

| Run | By | Result |
| --- | --- | --- |
| `testOnly *SchemaHoldSpec *TwitchConnectSpec` | me | 2 suites, 25 passed |
| e2e: settings group 1280x800, hel2269 six pipelines, hel2283 revoked grant | me | 5 passed |
| jest `TwitchAccountSection` | me | 10 passed |
| `e2e-shard.mjs plan` | me | the new spec is assigned to one leg, with the default weight |
| `scroll-after.txt`, `twitch-r4.txt`, `green-r4.txt`, `commit6.txt` | saved, read | 30, 110, 207, and 1431 + 14088 passed |

My first e2e attempt failed 5 of 5 because I left out `DEV_PORT` and it called port 5173. Its record stays in the log folder; it says nothing about the code.
The saved runs carry no code hash. The edits date from 11:28 and `scroll-after.txt` was saved at 11:31; my own runs carry the hash of this head.
Nobody has run the full backend suite locally at this head.

### The visible change

I took new screenshots of the longer line and opened two of the four: dark at 390 px (it wraps to two lines) and light at 1280 px (one line). Both read well and
line up with the neighbouring rows. The line is true: with the flag on, Add source offers "Reconnect Twitch" for such a grant.

- `/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/e2e-evidence/HEL-2283/sk2-settings-revoked-dark-390.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2283/evidence/e2e-evidence/HEL-2283/sk2-settings-revoked-light-1280.png`

### Acceptance criteria

All three are still met. The earlier report traced them, and the delta touches only the Settings line, which the revoked-grant tests cover in both themes at both widths.

### Verdict: CONFIRM

### Non-blocking notes

1. Name the `hel2269` and `SchemaHoldSpec` CI failures in the PR. If either fails again on the new head, treat it as a finding to investigate.
2. `e2e/shard-weights.tsv` has no row for the new spec and still weighs "shell" at its old 178 s. The table must not be edited by hand; the next regeneration fixes both.

### Servers

Started and stopped with `stop-servers.sh`: the last backend 1802679 (listener 1802997) and frontend 1802279 (listener 1802303), all confirmed gone. Two earlier
backends and one frontend were stopped the same way, but I did not record their PIDs. Both ports are free. My sbt run left no process. The `sbt run` processes 1756058, 1756108 and
1756282 started before my session and are not mine; I left them alone. The five throwaway users were deleted.
