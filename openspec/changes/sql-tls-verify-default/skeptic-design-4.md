## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed HEAD 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24 (branch bug/sql-tls-verify-default/HEL-1864). The change dir is
untracked, and I judged the artifacts as they are on disk.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/sql-tls-verify-default/HEL-1864`.
- **Earlier change requests are fixed in the text:**
  - Round 1/2 CR2: classification is Verify-only (D4).
  - Round 1/2 CR3: two carrier pieces, engine and connector-failure (D4, task 2.4).
  - CR4: MCP warning surfaces, including `update_data_source` and the `create_pipeline` inline root (D5, tasks 4.1-4.3).
  - Round 2 CR3: the detail panel shows the warning with the form closed (D5, task 3.3).
  - Round 3 non-blocking notes are all taken up:
    - both codecs, `DataSourceConfigCodec.scala:19` and `DataSourceProtocol.scala:44`, are both `jsonFormat8` on main, as the design says;
    - the rolling-deploy PATCH residual is in D7;
    - seam-fixture churn is in D6;
    - analyze-proposal is in the spec;
    - `create_pipeline` carries `tlsWarning`.
- **Ground-truth anchors hold.**
  - `SqlConnectorDriver.scala:81` has `useSSL=false&allowPublicKeyRetrieval=true`.
  - `SourceConfigEditService.scala:135` has `SqlEditable = Set("rowCap", "query")`.
- **Round 3 CR1 (existing SQL test suite), D6 (a) and task 2.75. Checked against the tree, and the plan does not hold.**
  - D6(a) defines the fixture-edit set as `grep -rlE "SqlConnectorDriver\.|SqlSource\(|SqlSourceConfig\(" backend/src/test`
    intersected with "files that start an embedded Postgres".
  - I ran that grep: 41 files. The "embedded Postgres" filter (`EmbeddedPostgres|zonky|...`) matches 422 test files,
    because nearly every spec uses the app-DB harness. So the filter barely narrows anything, and its meaning
    (direct use, or use through a support trait?) is undefined. The intersection is 26 files.
  - The grep **misses specs that build the config as a `SqlSourceConfigPayload(...)` or as raw JSON and connect to the
    non-TLS embedded Postgres.** All of these will go red under the new `Verify` default:
    - `services/sources/RowCapCreateAndSampleSpec.scala:59` (`SqlSourceConfigPayload(... embeddedPostgres.getPort ...)`).
      Round 3 named this file explicitly.
    - `api/routes/pipelines/PipelineAnalyzeProposalRoutesSupport.scala:153-154` (`sqlConfigPayload(... embeddedPostgres.getPort)`).
      Round 3 named this file explicitly too.
    - `services/sources/SourceConfigEditSpec.scala:33,154`.
    - `services/sources/SourceCreatePostInsertCleanupSpec.scala:97`.
    - `api/routes/pipelines/PipelineRunRoutesSpec.scala:99` (JSON `"port":${embeddedPostgres.getPort}`).
    - `services/pipelines/ProposalReadLimitStatusSpec.scala:66` (JSON inline SQL root on the embedded port).
    - `services/pipelines/PipelineRunServiceSeedSupport.scala:127` (JSON seed of a `sql` source on the embedded port),
      and every spec that mixes it in.
  - Two parts of the plan then contradict each other:
    - D6(a) requires that the diff's fixture edits **equal** the recorded list, and that "the change to each is exactly
      the helper call, nothing else".
    - The missed files must still be edited for the suite to pass, so either the rule is broken or the suite stays red.
    - The JSON-config specs cannot take "the helper call" at all, because a Scala `SqlSourceConfig` helper does not
      apply to a JSON string.
  - So the evaluator's check ("diff equals list") would flag legitimate edits, or would be waived ad hoc. That brings
    back the exact risk round 3 raised: bulk fixture edits nobody can tell apart from defect-hiding.
- **FakePgJdbc** (used by `SqlPoolSpecSupport`) is a JDBC-level proxy, not a wire server, so the pool specs that use it
  are probably unaffected by TLS. I did not prove this. It is one more reason the set must be derived empirically
  rather than by grep.

### Verdict: REFUTE

### Change Requests

1. **D6 "Existing SQL test suite" (a) and tasks 1.25/2.75: define the fixture-edit set by an observed red, not by a
   grep that misses files.** The current grep misses at least seven connecting specs or support files listed above,
   including two that round 3 named (`RowCapCreateAndSampleSpec`, `PipelineAnalyzeProposalRoutesSupport`). The
   "intersected with files that start an embedded Postgres" filter is also undefined and nearly vacuous (it matches
   422 files). Replace (a) with a criterion the evaluator can check and that cannot hide a defect, for example:
   - (i) After the `Verify` default and the `SqlTls` mapping land, but **before** any existing spec is edited, run the
     backend shards that cover connectors, sources, pipelines, proposals and routes. Record every failing spec, with
     its failure message, into `.concertino/runs/HEL-1864/evidence/tls-fixture-files.txt`, plus the raw output as
     `.txt`.
   - (ii) A file is admitted to the edit set only if its recorded failure is the TLS refusal: `SqlTlsRefusedException`
     or the exact `SqlTls.RefusedMessage`, or a status or assertion mismatch whose body carries that message. Any other
     red is a defect to investigate, not a fixture to edit.
   - (iii) Allow exactly two edit shapes:
     - the shared helper call, for Scala `SqlSourceConfig` and `SqlSourceConfigPayload` builders (the helper must
       cover both types, or name one helper per type);
     - adding `"tlsMode":"insecure"` to a JSON SQL config literal.
     Support files (`*Support.scala`) are edited at the builder, once.
   - (iv) The evaluator checks that the set of edited existing test files equals the recorded red set, and that every
     hunk in them is one of the two allowed shapes.
   - (v) After the edits, re-run the same shards. Every file in the red set must now be green.
   - Also state where the shared helper lives, because its own file is a new or edited test file outside the set.
   - Update task 1.25 to match: the list is recorded from the red run, after the default flips and before edits. It is
     not recorded before implementation from a grep.

### Non-blocking notes

- **Frontend and MCP tests.** These assert on request bodies, so `buildConfig()` always carrying `tlsMode` will change
  them. Examples: `SqlTab.test.tsx`, `TestConnectionAffordance.test.tsx`, `dataSourceService.test.ts`,
  `helio-mcp/src/tools/updateDataSource.test.ts`, `rowCapSeam.test.ts`.
  - These are legitimate contract changes.
  - Apply the same "only adds `tlsMode`" hunk rule to them, so the evaluator can review them the same way.
- **Seam fixtures.** The seam fixtures (`source-config-edit/`, `row-cap/`) are covered by D6 already. Confirm the
  regenerated JSON differs only by the added `tlsMode` key.
- **Positional constructor.** `SqlSourceConfigPayload` is built positionally in about 26 test files. Adding a ninth
  field with a default keeps them compiling. Place `tlsMode` last, after `rowCap`, so no positional call site shifts
  meaning.

`head_sha` reviewed: 32b6a5dfc6e09b9b0ba60c1e1b01c373d1cd6d24.
