## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 86e4587d8a5daf6d263ec1f4106ae6f34500ce8c (planning artifacts uncommitted in the change dir).

### What I verified (with evidence)

- **Defect premise is real.** `RestPaginatedRunSpec.scala` `/big` handler copies `req.uri.query().get("key")` into the
  `Link` target (`s"&key=$k"`), and the test asserts only `include(s"key=$Secret")`. Under an identity `reapplyAuth`
  the followed page URI is the stub's Link target, which carries the key, so the test is green. Confirmed by reading
  `RestPagination.next` (Link case: `resolve(t, current)`) and `RestPagedFetch.loop` (`first.withUri(reapplyAuth(next.uri))`).
- **(a) Per-style analysis is correct.**
  - `link` and `next_url`: `RestPagination.next` resolves a server-supplied string against `current`. Key on page 2+
    therefore comes only from `reapplyAuth` once the stub stops echoing it. Correct.
  - `cursor`/`page`/`offset`: `next` builds from `withParam(first, ...)`, where `first` is the `firstUri` value
    `RestPagedFetch.fetch` passes (`RestPagination.firstUri(pagination, request.uri)`, NOT the reapplied one).
    `request` comes from `composeRequest`, whose `uri` already went through `injectAuthQueryParam` (driver line ~179),
    and `withParam` preserves every non-target pair. So the key is carried by construction and an identity mutation
    of `reapplyAuth` is unobservable there. Correct; writing api_key tests for them would recreate the non-evidence
    this ticket removes. (Only exception: a config whose cursor/page/offset param name equals `apiKeyName`, a
    pathological config outside this ticket.)
  - `injectAuthQueryParam` drops all existing `apiKeyName` pairs before appending (driver line ~269), so
    "exactly one" is the correct expectation.
- **(b) next_url scope is justified.** The driver brief requires checking cursor/next_url/page/offset for the same
  echo pattern; next_url is the only other style with a server-supplied next URI, same file, test-only, no production
  change. Not drift.
- **(c) The mutation plan proves failure.** With `uri => uri` in `fetchPaged`: page 1 is `request` unchanged (link and
  next_url have `firstUri == request.uri`, so `first = request`, still keyed); page 2 is the key-free stub URL, so
  `getAll("key")` is `List()`, not `List("sekret")`: red. Running main's spec under the same mutation is green
  (echo). The paired red/green is the right proof. The design also asserts the stub's emitted next URLs carry no key,
  which stops the defect from silently returning.
- Relative `next` (`/bignext?p=N`) resolves against the current absolute URI to the same origin, so the
  `sameOrigin` guard will not refuse it.
- `rootSelector` is a real `RestApiConfig` field (`model.scala:303`), so the `items` root selector is expressible.
- No placeholders/TBDs; proposal, design and tasks agree; every AC (stub key-free, exactly one key per request,
  mutation turns it red) maps to tasks 1.1/1.3/1.4.

### Verdict: CONFIRM

### Non-blocking notes

1. `seedPipeline` currently writes only `connectorId/endpoint/queryParams/pagination`; the next_url test needs it to
   also emit `"rootSelector":"items"`. Tasks do not say this; the executor should extend the helper with an optional
   parameter rather than duplicate it.
2. The new emitted-next-URL record (and `log`) is shared across tests in a single spec instance; clear both at the
   start of each api_key test.
3. Task 1.5/1.6: run main's spec by temporarily overwriting the file from the resolved base
   (`resolve-review-base.sh`), not a bare local `main` ref, and confirm the spec file is restored before 1.6. Task
   1.6's `git diff main --stat` should likewise use the resolved base SHA.
4. Keep page sizes so 3 requests reach the 1000-row cap on `/bignext` too (500 rows/page), so `size 3` holds.
