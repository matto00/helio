## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `6727d9f0b26e379cd0e042767dd67dd470da8c17`. The new commits are 51dd63706 (red) and 6727d9f0b (fixes). The
live base is `b6cbf00bdaf5256a1fa9d919a26450d201fec7ef` (resolve-review-base.sh). The cycle-2 delta was reviewed as
`git diff 4f99449f4..HEAD`. The cycle-1 review (evaluation-1.md) stands for everything this delta does not touch.

### Phase 1: Spec Review — FAIL

- CR1 (the done-when spec is a guard) is done. The `ConnectorCustomHeadersDoneWhenSpec` Scaladoc now states the whole
  spec is a GUARD that is green on main, that the POST Content-Type leg cannot tell the feature from its absence, and
  which specs are the real reds. It also says why `driver.fetch` stands in for a source route. The third test is
  renamed "(control: the stub refuses a header-less GET)". PASS.
- CR2 (design.md) is only partly done. The D3 honest note and the first half of D8 are corrected. But two places still
  carry the old false label, which contradicts the corrected D3 and the spec's own Scaladoc:
  - design.md:109 (D8, last sentences): "Legs: ...; **RED leg**: the same GET connector without the header gets the
    stub's `400`."
  - tasks.md:32 (task 4.6): "Content-Type POST leg, preflight GET leg, **no-header red leg**".
  
  These are the same mislabel CR1 removed from the test title. If they ship, the archived design claims a red that never
  existed. FAIL (CR 1 below).
- Everything else from cycle 1 is unchanged and still PASS: ACs, scope, regressions, API contract and constraints.
  Per-header messages lost their `defaultHeaders:` prefix. The helio-api-contract skill describes the rules and not the
  wording, so it needs no update. `git grep` finds no remaining reference to the old prefix in backend, frontend/src,
  e2e or the skills.

### Phase 2: Code Review — PASS

Fresh gates (mine; outputs are in `.concertino/scratch/HEL-1717/eval2-*.txt`):
- `npm ci` (frontend) OK.
- `npm run lint`: 24 errors, all in the rendered `scripts/concertino/**/*.cjs` (CON-313). Zero errors outside them.
  `eslint --max-warnings=0` on every changed ts/tsx file: exit 0.
- typecheck 0, format:check 0, frontend build 0.
- `npm test`: root 135/135 suites (1384 tests), frontend 1340/1340 suites (13452 tests, 3 more than cycle 1).
- `nice -n 19 sbt -J-Xmx3g testOnly com.helio.domain.connectors.* com.helio.services.sources.* com.helio.api.routes.sources.*`:
  148 suites, 1982 passed, 0 failed, 6 canceled. hel1468-guard reports failed=0. All 6 cancels are the same pre-existing
  tests that only run when an env var is set; none is in a HEL-1717 spec. This shard is wider than the executor's claimed
  808-test shard, and it passes.
- Playwright `e2e/hel1717-connector-custom-headers.spec.ts`: 3/3 passed. It ran on fresh servers (started at 02:14, after
  the HEAD commit at 02:05) with the lane DATABASE_URL exported, 2 workers, and the teardown deleted its 3 users.
- Red evidence: red2-backend.txt has 2 failures (the PATCH CR/LF prefix assertion and the no-`defaultHeaders`-key
  test). red2-jest.txt has 3 failures (Content-Type parity and the two stale-error tests). The server test "refuse
  `application/json; charset`" passed on red. That is correct, because the server already refused that value, and the
  test is not presented as red.
- Skipped hooks: both new commits disclose `git commit -n` (CON-313, and the red commit) in their messages.

Delta review:
- `ConnectorHeaders.scala`: message text only, with no rule change. Messages still name the header and never the value.
  The PATCH CR/LF route test pins that. PASS.
- `connectorHeaders.ts:12-14`: `MEDIA_TYPE` now requires `; name=token|"quoted"` parameters. Jest pins three cases. I
  checked live: `application/json; charset` now gets the inline row error "Content-Type must be a media type such as
  application/json." and Create is disabled. `application/json; charset=utf-8` creates, and the stored config is
  `{"Content-Type":"application/json; charset=utf-8"}`. PASS.
- Create and Edit modals: `onChange` clears `error` on any header-row edit. Two jest tests cover it, red first. The
  inline arrow is fine. PASS.
- No file is over ~400 lines. ConnectorModals.headers.test.tsx grew from 218 to 256. PASS.

### Phase 3: UI Review — PASS

On a running app (7149/10056, lane DB), I checked the parity change live (above). Cycle 1's layout, theme, keyboard
and breakpoint findings are unaffected, because the delta changes no markup and no CSS. Live raw-API create with a
CR/LF value got: `400 {"message":"Header 'X-A' has a value with a line break or NUL character"}`. That is the new
wording, with no value echoed. Console showed only my deliberate 400. Cleanup:
- The servers were stopped with stop-servers.sh and both ports are free.
- The throwaway user `1a561395-fd1c-4457-9f60-398269ac25b7` and connector `9c78346b-...` were deleted by exact id
  (buildUserDeleteSql) from helio_hel1717.
- The browser is left on about:blank with no dialog open.

### Overall: FAIL

### Change Requests

1. Finish cycle-1 CR2. These are text-only edits, with no code or test change:
   - `openspec/changes/connector-custom-request-headers/design.md:109`: replace "RED leg: the same GET connector
     without the header gets the stub's `400`" with "a stub control: the same GET through a connector without the
     header gets the stub's `400` (green on main, like the whole spec; see D3)".
   - `openspec/changes/connector-custom-request-headers/tasks.md:32` (task 4.6): replace "no-header red leg" with
     "no-header stub control (the whole spec is a guard, green on main)".

### Non-blocking Suggestions

- `MEDIA_TYPE` accepts any `"[^"]*"` quoted parameter. Pekko's parser also handles backslash escapes inside a quoted
  string, so a rare escaped value may still differ between client and server. The server stays the authority and its
  400 is shown, so this is acceptable as is.

Follow-up candidates (not filed): unchanged from evaluation-1.md (the KeyValueListField per-row accessible names, MINOR).
