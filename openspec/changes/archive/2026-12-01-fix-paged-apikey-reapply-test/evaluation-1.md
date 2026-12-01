## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: b0ab19ec6102ae68915fb318c7c382065c7b888d, base 86e4587d8a5daf6d263ec1f4106ae6f34500ce8c (live-resolved).
Diff: `backend/src/test/scala/com/helio/services/pipelines/RestPaginatedRunSpec.scala` (+30/-9), plus openspec artifacts and
three evidence `.txt` files. No `src/main` file, no schema, no migration, no frontend file.

### Phase 1: Spec Review — PASS
Issues: none.
- AC1 (stub no longer puts the key in `Link`): `/big` now builds `http://localhost:$port/big?p=N` with no key; the request's
  `key` is no longer read by the stub.
- AC2 (exactly one `key=sekret` on every request): `Uri(r).query().getAll("key") shouldBe List(Secret)` per logged request,
  plus `requests should have size 3`, plus an assertion that every stub-emitted next URL (recorded in `emittedNext`) carries
  no `key` and that the record is non-empty, so a later re-introduction of the echo fails the test.
- AC3 (mutation turns it red): reproduced independently (see Phase 2).
- Driver brief: no production change (verified, `git diff --stat` base...HEAD has no `src/main`); mutation not committed
  (working tree clean after my revert); per-style coverage written in `files-modified.md` and checked against the code:
  - `link` (`RestPagination.next`, line 186) and `next_url` (lines 187-191): next URI is server-supplied and resolved
    against the current URI, so the key on pages 2+ comes only from `reapplyAuth` (`RestPagedFetch.scala:85`). Both are
    now covered.
  - `cursor` / `page` / `offset` (lines 194-206): next URI is `withParam(first, ...)`, where `first` is
    `RestPagination.firstUri(pagination, request.uri)` (`RestPagedFetch.scala:49`, passed to `next` at line 77) and
    `request.uri` already carries the key from `composeRequest` (`RestApiConnectorDriver.scala:179`). `withParam` keeps
    other pairs, so the key is carried by construction and an identity `reapplyAuth` mutation is unobservable. The
    "not covered, by design" statement is accurate.
- No real defect exposed (both styles green unmutated), so no scope escalation was needed.
- Tasks 1.1-1.7 all checked and match the diff. `skip_specs: true` is correct (no behavior change).
- workflow-state.md `CONSTRAINTS: []`; nothing to honor beyond the standing brief constraints.

### Phase 2: Code Review — PASS
Issues: none.

Gates run by me (in WORKTREE_PATH, CLEAN_WORKTREE not set):
- `sbt -J-Xmx3g "testOnly com.helio.services.pipelines.RestPaginatedRunSpec"`, unmutated: 4/4 passed, exit 0.
- Mutation `uri => injectAuthQueryParam(uri, authShape, credentialValue)` -> `uri => uri` at
  `RestApiConnectorDriver.scala:542`, same spec: exit 1, 2 passed / 2 failed, both new api_key tests fail with
  `List() was not equal to List("sekret") (RestPaginatedRunSpec.scala:179)`; the two truncation tests stay green. Reverted
  with `git checkout --`; `git status --short` empty afterwards. This matches the committed `evidence/red.txt`.
- `sbt -J-Xmx3g testFull` (lane DB env per C14): run under a hard 570 s cap so it could not outlive the tool timeout (C5).
  The cap was reached (exit 124) after 4,741 passing tests with zero failures; the run did not finish. No stray process left.
  Given that the only Scala change is one self-contained spec file (no shared helper, nothing else imports it) and that
  file was run to completion both ways, I do not treat the incomplete full run as blocking; CI's full backend job is the
  complete measurement.
- `check:scala-quality` clean (soft warnings are pre-existing, none for this file), `check:openspec` clean,
  `check:repo-integrity`, `check:test-temp-dir-hygiene`, `check:no-credential-leak`, `format:check` all exit 0.

Review:
- Assertion is parsed (`query().getAll`), not substring, so a duplicated key fails. DRY: the shared
  `assertKeyReappliedOnEveryRequest()` serves both tests; `seedPipeline` got an optional `rootSelector` rather than a second
  helper. No dead code, no TODOs. Comments explain why, not what.
- Evidence `.txt` files contain only the test literal `sekret` (2 occurrences in red.txt, in the failure message) and no
  real credential or env content.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. No servers started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- design.md Decision 4 says the evidence logs go under `.concertino/runs/HEL-1902/evidence/`; they were committed under
  `openspec/changes/fix-paged-apikey-reapply-test/evidence/` instead. Harmless, but the PR body should cite the real path.
- The `emittedNext` check uses substring `should not include "key"`; fine for these fixed URLs, but a parsed
  `Uri(u).query().get("key") shouldBe None` would match the style of the main assertion.
