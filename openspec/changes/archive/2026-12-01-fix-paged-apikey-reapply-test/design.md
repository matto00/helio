## Context

See proposal.md - Why. The key is applied by `composeRequest` (via `injectAuthQueryParam`) on request one and re-applied
on every followed page by the `reapplyAuth` function `RestApiConnectorDriver.fetchPaged` passes to `RestPagedFetch`
(`loop(first.withUri(reapplyAuth(next.uri)), ...)`). `injectAuthQueryParam` drops any existing pair named `apiKeyName`
before appending the credential, so re-application yields exactly one `key` pair.

Per-style origin of the next URI (`RestPagination.next`):

- `link`: `Link` header target resolved against the current URI (server-supplied).
- `next_url`: body string at `nextUrlPath` resolved against the current URI (server-supplied).
- `cursor` / `page` / `offset`: `withParam(first, ...)` where `first` is `RestPagination.firstUri(pagination, request.uri)`
  and `request.uri` already carries the key from `composeRequest`.

## Goals / Non-Goals

**Goals:** a link test and a next_url test that go red when the driver stops re-applying the key; a stated, evidenced
per-style coverage verdict for the PR.

**Non-Goals:** any production change; api_key tests for cursor/page/offset (see Decision 3).

## Decisions

1. **Stub emits key-free next URLs.** `/big` sets `Link: <http://localhost:$port/big?p=N>; rel="next"`; a new
   `/bignext` route returns `{"items":[...],"next":"/bignext?p=N"}` (root selector `items`, `nextUrlPath` `next`). The
   stub also records each next URL it emitted, and the test asserts none contains `key`, so the test itself proves the
   key on pages 2+ cannot come from the stub. Alternative (assert only the count) rejected: it would silently regain
   the echo defect if someone re-adds the key to the stub.
2. **Exactly-one assertion by parsing, not substring.** For each logged request, `Uri(...).query().getAll("key")` must
   equal `List("sekret")`. Substring `include("key=sekret")` passes for duplicated keys and is what the ticket replaces.
   Keep `requests should have size 3` (pages 1-3 reach the 1000-row cap).
3. **cursor/page/offset are not given api_key tests.** Their next URIs derive from `first`, which already carries the
   key, so the `reapplyAuth` mutation is unobservable there: a test would be green under the mutation, i.e. the same
   class of non-evidence this ticket removes. The PR states: link covered, next_url covered, cursor/page/offset key
   carried by construction (no api_key test; a re-application mutation is not observable for them).
4. **Mutation.** In `RestApiConnectorDriver.fetchPaged`, replace the `reapplyAuth` argument
   `uri => injectAuthQueryParam(uri, authShape, credentialValue)` with `uri => uri`. Run the full spec file: new link and
   next_url tests red; then run the ORIGINAL spec (from main) under the same mutation: green (proves the old test was
   non-evidence). Revert with `git checkout -- <file>` and confirm `git diff --stat` touches only the spec. Logs as
   `.txt` under `.concertino/runs/HEL-1902/evidence/` and committed red run per C12.

## Risks / Trade-offs

- [Mutation accidentally committed] -> executor reverts via `git checkout --` and the evaluator checks the branch diff
  touches only the spec file plus openspec artifacts and evidence `.txt`.
- [Edit collides with HEL-1903 driver split] -> no committed driver edit; only a temporary local mutation.
- [Shared helper changes alter test 1/2] -> tests 1 and 2 keep their assertions; `/big` key removal does not affect
  `c-plain` runs (they never send a key).

## Planner Notes

- Self-approved: adding the next_url case (same exposure class as link, same file, test-only).
- Self-approved: `skip_specs: true`; `rest-source-pagination` already states the credential requirement.
