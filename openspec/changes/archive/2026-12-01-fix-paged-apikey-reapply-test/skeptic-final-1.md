## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: b0ab19ec6102ae68915fb318c7c382065c7b888d. Base resolved live via `resolve-review-base.sh`: 86e4587d8a5daf6d263ec1f4106ae6f34500ce8c.

### What I verified (with evidence)
- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/restpaginated-apikey-test-fix/HEL-1902`.
- Scope: `git diff --name-only BASE...HEAD -- backend/src/main` lists 0 files. The only Scala change is `backend/src/test/scala/com/helio/services/pipelines/RestPaginatedRunSpec.scala`. Everything else is openspec artifacts and evidence `.txt` files. This is test-only, as the ticket requires. `RestApiConnectorDriver.scala` was not touched (HEL-1903 owns it).
- AC1, the stub no longer puts the key into `Link`: the `/big` handler builds `nextUrl = http://localhost:$port/big?p=N` with no key, and the old `key` echo is deleted. Every emitted next URL is recorded in `emittedNext`. The test asserts that list is non-empty and that no entry contains `key`. The new `/bignext` (next_url) stub also emits key-free relative URLs.
- AC2, exactly one `key=sekret` on every request: `Uri(r).query().getAll("key") shouldBe List(Secret)` runs on all 3 logged requests, for both link and next_url. This parses the query and does not match substrings.
- Fresh green run, unmutated: `sbt -J-Xmx3g "testOnly ...RestPaginatedRunSpec"` exited 0 with 4/4 succeeded. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1902/skeptic-green.txt`.
- AC3, the mutation turns the tests red. I reproduced this myself. I changed `RestApiConnectorDriver.scala:542` from `uri => injectAuthQueryParam(uri, authShape, credentialValue)` to `uri => uri`. The spec exited 1 with 2 passed and 2 failed. Both new api_key tests failed with `List() was not equal to List("sekret") (RestPaginatedRunSpec.scala:179)`, and the two truncation tests stayed green. This matches the committed `evidence/red.txt`. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1902/skeptic-red.txt`.
- An extra probe that nobody else had run, to check that "exactly once" catches something real: a mutation that appends a second `key=sekret` on every page re-application. Exit 1. Both api_key tests failed with `List("sekret", "sekret") was not equal to List("sekret")`. So the exactly-once assertion catches duplication as well as a missing key. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1902/skeptic-dup.txt`.
- Both mutations were reverted with `git checkout --` on that file. Afterwards `git status --short` shows only the pre-existing untracked `evaluation-1.md`. Nothing was committed.
- Per-style coverage statement in files-modified.md, checked against the code:
  - In `RestPagedFetch.scala:49-50,77,85`, the first URI comes from `RestPagination.firstUri(pagination, request.uri)`, and `request.uri` already carries the key from `composeRequest`.
  - In `RestPagination.scala:156-166`, `firstUri` for page/offset is `withParam` on that URI, which keeps the other pairs. For cursor, `next` builds `withParam(first, cursorParam, v)`, as it does for page and offset.
  - So for cursor, page and offset the key is carried by construction. A `reapplyAuth` mutation cannot be observed there, and a test for those styles would stay green under it. That would be non-evidence.
  - Link and next_url resolve a server-supplied URL, so they are the only exposed paths, and both are now covered.
  - The statement is accurate and honest.
- Evidence hygiene: in the evidence files the only "secret"-matching lines are compiler warnings about `SecretFieldSpec`. They contain no env content and no real credential.
- Design-gate notes and tasks match the diff. There is no UI change, so step 4 does not apply and no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- The `emittedNext` check uses a substring test (`should not include "key"`). It is correct for these fixed stub URLs. A parsed `Uri(u).query().get("key") shouldBe None` would be stricter and match the main assertion's style.
- design.md Decision 4 names `.concertino/runs/HEL-1902/evidence/` as the evidence location, but the files were committed under `openspec/changes/fix-paged-apikey-reapply-test/evidence/`. The PR body should cite the real path. The evaluator noted this too.
- My three sbt logs are in the persistent lane scratch dir, outside the worktree. They are corroboration only. The CONFIRM rests on the reproduced test outcomes quoted above, not on file mtimes.
