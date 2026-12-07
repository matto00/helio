## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed HEAD 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24 (branch bug/sql-tls-verify-default/HEL-1864). The change dir is
untracked, so I judged the artifacts on disk. The owner rulings are not reopened.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/sql-tls-verify-default/HEL-1864`.
- **Anchors still hold on main:**
  - `SqlConnectorDriver.scala` is 377 lines.
  - `fetchPooled` is at line 303, and its `SqlReadLimitException` arm is at line 315 (D4 says ~315).
  - The unpooled `fetch` is at line 363.
  - `SqlEditable = Set("rowCap", "query")` is at `SourceConfigEditService.scala:135`.
  - `SourceReadLimits.isLimitError` is at line 83.
  - The latest migration is V154, so `V<next>` is taken live (D7). That is correct.
- **Round 4 CR1 is taken up in the text.** D6(a)(i)-(v) and tasks 2.7a/2.75 now define the edit set by an observed red,
  allow two edit shapes, name the helper (`SqlTestTls.scala`), add the evaluator equality check and the green re-run,
  and put `tlsMode` last. The frontend/MCP "only adds `tlsMode`" rule is also in. The remaining question was whether
  the result is concrete, checkable and unable to hide a defect. Checked against the test tree, three parts are not.
  - **(i) Scope is undefined, and it misses connecting specs.**
    - The red run covers "the backend shards covering connectors, sources, pipelines, proposals and routes".
    - This repo's backend shards are hash partitions (`HELIO_TEST_SHARD_INDEX` 0-3, `backend/project/TestShards.scala`,
      `.github/workflows/ci.yml:237`), not packages. So the phrase names no runnable set.
    - Read as packages, it misses specs that connect to the non-TLS embedded Postgres through a SQL config. All of
      these will go red under `Verify` in CI:
      - `domain/engine/SqlSourceRowCapSpec.scala:35`
      - `domain/engine/SqlSourceReadLimitEngineSpec.scala:36`
      - `domain/engine/InProcessPipelineEngineConnectorsSpec.scala:57-59`
      - `api/AuditMutationInstrumentationRefreshSpec.scala:227-247` (an SQL create plus a refresh that expects `200`)
    - So round 4's failure mode is back: CI-red files get edited outside the recorded set, which breaks (iv), or
      they stay red.
  - **(ii) The admission test rejects real TLS reds.**
    - A file is admitted only if its recorded failure output carries the TLS refusal or its exact message.
    - Many TLS-caused reds print no such text. ScalaTest does not print HTTP bodies, and `.toOption.get` on a `Left`
      prints `None.get`. Examples:
      - `SqlSourcePoolingServiceSpec.scala:111`: `await(sources.preview(...)).toOption.get` fails as
        `NoSuchElementException: None.get`.
      - `AuditMutationInstrumentationRefreshSpec.scala:247`: `status shouldBe StatusCodes.OK` fails as
        "422 Unprocessable Entity was not equal to 200 OK".
      - `PipelineRunRoutesSpec.scala:146-148`: `resp.status shouldBe RunStatus.Succeeded` fails as a run-status
        mismatch, with the TLS text only in the DB `errorLog`.
    - Under (ii) each of these is "a defect to investigate, never a fixture to edit". So the rule cannot be followed
      for real cases, and the evaluator will have to waive it ad hoc. That is the exact risk round 3 and round 4
      raised.
  - **(iv) The equality check contradicts (iii) for support files.**
    - (iii) has a `*Support.scala` file edited once, at its builder. Examples: `PipelineRunServiceSeedSupport.scala`,
      `SourceServiceSupport.scala`, `PipelineAnalyzeProposalRoutesSupport.scala`, `SqlPoolSpecSupport.scala`.
    - The red set records failing *specs*. A support file is never a failing spec, and a red spec fixed through its
      support trait is never edited.
    - So "edited existing backend test files equal the recorded red set (plus the helper file)" is false by
      construction whenever a support builder is the fix. Nothing in the plan maps a red spec to the file that is
      actually edited.
- **Other areas.** D1-D5 and D7 are unchanged from round 4, which found them sound. I re-checked the anchors above and
  found no new contradiction. The specs match the design: the warning surfaces, owner-only edits, the `422` surfaces,
  and the pool fingerprint.

### Verdict: REFUTE

### Change Requests

1. **D6(a)(i) and task 2.7a: define the red run as a runnable command over the whole backend suite.**
   - For example, `sbt testFull` once per `HELIO_TEST_SHARD_INDEX` 0..3 with the CI count, each under C4/C5, in the
     background if needed. Every SQL-config spec is then in scope wherever its package is.
   - Name the command in the design, so the evaluator can re-run exactly that.
   - At minimum the red set must be able to contain `domain/engine/*` and `api/AuditMutationInstrumentationRefreshSpec`.
2. **D6(a)(ii): replace "the failure output carries the TLS message" with a causal attribution check.**
   - Example:
     - (a) the red run is taken with the `Verify` default;
     - (b) a control run of exactly the red set, with only the default temporarily set to `Insecure` (an
       uncommitted, single-line probe, its diff recorded in the evidence), is all green;
     - (c) a file is admitted only if it is red in (a) and green in (b).
   - Anything red in both runs is a defect to investigate.
   - Record both runs as `.txt`.
   - This admits the `None.get`, status-mismatch and run-status reds cited above. It still cannot hide a non-TLS
     defect, because the only variable is the default.
3. **D6(a)(iii)/(iv) and task 2.75: make the evaluator's equality check account for support files.**
   - `tls-fixture-files.txt` must map each red spec to the one file edited for it: the spec itself, or the
     `*Support.scala` (or other shared builder) it mixes in.
   - (iv) then checks that the edited existing test files equal the set of mapped edit targets, plus `SqlTestTls.scala`,
     and that every hunk is one of the two shapes.
   - State that a support-file edit may turn on `insecure` for non-red specs that mix it in, and that this is accepted
     (or forbid it and require a per-call-site edit). Pick one, so the evaluator is not left to decide.

### Non-blocking notes

- **Vacuously green specs.** Some specs that use the embedded Postgres stay green after the flip but no longer exercise
  a working connection. Example: `RowCapCreateAndSampleSpec.scala:57-61`, where create still returns its envelope with
  `fetchError` and only `rowCap` storage is asserted.
  - The red-set rule leaves them unedited, which is acceptable: what they assert is unchanged.
  - The PR note should say that such specs exist, so nobody reads "all green" as "all still connect".
- **The control run (CR2) shows (v) is sufficient.** If the red set is green both under the `Insecure` default probe
  and after the shape edits, the edits are shown to be equivalent to the opt-out and nothing more.

`head_sha` reviewed: 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24.
