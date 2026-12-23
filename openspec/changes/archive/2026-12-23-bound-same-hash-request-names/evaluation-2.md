## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `49162a2842ead7388ab12de24d5c0d565f11d55d`. The base `8969f98fea5a28c3f74cb8ef3b98adf093f9a74e` was resolved live with resolve-review-base.sh. The branch merged origin/main, which brought in HEL-2216.

Lane commits reviewed since evaluation-1:
- 8f307f37d: red, cycle 2
- 1bdba96b4: fix
- 42a23a020: red, S3
- 27fe30d7d: S3 fix and planning updates
- 49162a284: merge of origin/main

The diff against the new base has no `frontend/` file.

### Fresh gate evidence (my own runs, in WORKTREE_PATH)

- **Backend suite.** `sbt testFull` ran over every suite in 8 CI-style shards (`HELIO_TEST_SHARD_INDEX=0..7`, `HELIO_TEST_SHARD_COUNT=8`, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`, lane `DATABASE_URL` exported). Each shard took 300-339 s.
  - Result: **14,552 succeeded, 0 failed.** The total and every per-shard count match the executor's `gate-shard0..7.txt`.
  - Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2221/eval2-shard0.txt` .. `eval2-shard7.txt`.
- **CPU probes in that run** (budget `RequestCpu.BudgetMs` = 600):
  - The highest best-of-3 is 300 ms: draft save, 16,000 client ids. Its runs were 890, 350 and 300 ms.
  - Analyze-proposal at 16,000 client ids: 50 ms best of 3. On the cycle-1 code, `red-run-cycle2.txt` shows 5,470 ms.
- **Hook steps by hand:** `check:scala-quality`, `check:openspec`, `format:check` and `check:schemas` all pass.
- **Root `eslint .`:** 34 errors, all in the gitignored rendered `scripts/concertino/*.cjs`. Every cycle-2 commit, the merge included, says in its message that the hook was skipped (`-n` / `HUSKY=0`) and why (CON-313). CON-185 is satisfied.

### evaluation-1 change requests

| CR | Status | Evidence |
| -- | -- | -- |
| 1 DraftDiff past 400 lines | **closed** | `DraftDiff.scala` is 389 lines (base 396). `orderParentsFirst` moved to the new `DraftParentOrder.scala` (20 lines) with the body unchanged. No file this PR creates or grows is past about 400 lines: `FormPanel.scala` is 397 (base 389), the largest new lane spec is 125. |
| 2 analyze-proposal client ids | **closed** | `PipelineProposalAnalyze.analyzeProposal` runs `ProposalClientIds.checkAnalyze` before `validateStepKinds`, so before :66/:121. Pinned by the 9/8 boundary and the 16,000 probe in `ProposalSameHashRoutesSpec`. Red evidence is in `red-run-cycle2.txt`. |
| 3 untested refusals | **closed** | New specs cover Output (create with slot names, create with column names, PATCH), form panel, form submit (JSON and multipart), shape (422), draft save, proposal validate/apply/analyze (client ids, inline REST headers and parameters, step config 422) and source (CSV overrides, bare-url infer/test). Mutations M5-M17 each name the spec test that went red. All suites are green in my run. |
| 4 D4 sites from task 3.2 | **closed** | `FillNullStep` now uses a `java.util.HashMap`. An absent key reads as `null`, the old seed, so behaviour is the same. `OutputRowsQueryParsing:77` uses a sorted set and reports the first repeat in request order (before, the order was HashMap order and so unspecified). FormSubmission and FormSchemaConsistency were examined and left as they are, with a reason in enumeration.md that I checked. |
| 5 AnalyzeWithAi message order | **closed** | `DistinctNames.repeatedInOrder` uses a LinkedHashSet in first-repeat order, which equals `names.diff(names.distinct).distinct`. Pinned by `AnalyzeWithAiDuplicateOrderSpec` ("b, a"), which is red in `red-run-cycle2.txt`. |
| 6 planning artifacts | **closed** | design.md D7 now lists shapes under 422 by the route-existing-status rule. enumeration.md adds rows for shapes, forms, proposal step configs, analyze, request-wide preview rows and trimmed draft ids. Task 1.2 now states plainly what is not probed. mutations.md has M5-M17. |

### Driver-relayed security items

- **S1 (draft ids that share a hash only after trimming): closed.** `DraftCallerNames.names` counts each id both as sent and trimmed, and now includes `roots[].sourceId`. The check counts distinct strings, so an untrimmed-equal id counts once and ordinary drafts are unaffected. Undo restore (`allowExplicitIds`) still skips the check (C1). Pinned by the "only once trimmed" test, which is red on the cycle-1 code.
- **S2 (preview row keys over the limit only as a union): closed.**
  - `frameKeysProblem` unions every row key across roots, lanes and sources in a `java.util.HashSet`. Same-hash bins treeify, so the union stays cheap. It runs before `structure`.
  - Frames are capped (8 roots, 8 lanes, 8 sources, 10,000 rows each), and the per-row check still runs first.
  - The reason for leaving `LookupStep:90` alone holds. Its keys come from source reads (bounded per read by HEL-2212) or from preview frames (now bounded request-wide), and `JoinColumnNaming.resolveWithKey` builds its own set anyway.
- **S3 (analyze-proposal static columns and step config names): closed.**
  - `checkAnalyze` refuses (400) more than 8 same-hash names in one union of inline static column names and every step config's keys and string leaves.
  - Validate and apply already refuse through `validateStatic` (400) and `rawConfigProblem` (422). `ProposalSameHashRoutesSpec` pins static columns on all three routes.
  - Analyze answers 400 where validate/apply answer 422 for a step config. That matches analyze's existing answer for a bad body.
  - Inline REST names on analyze go through `paginationProblem` (PipelineProposalAnalyze.scala:309), which now runs `namesProblem`.
  - The MCP mapping in mutations.md matches the route wiring I read.

### Phase 1: Spec Review — PASS

Issues: none. Every acceptance criterion is addressed:
- AC1: sites listed with an approach for each (enumeration.md).
- AC2: 400/422 per D7, `ErrorResponse`, no name quoted.
- AC3: red then green for every class, plus the cycle-2 probes.
- AC4: existing suite unchanged and green; 8/9 boundaries; chain/swap order.
- AC5: SKILL.md line.
- AC6: no migration.

The C1 constraint is honoured:
- The check runs only on write and request paths.
- Stored reads never refuse.
- A sorted map (TreeMap) is built only when `tooManySameHash`; otherwise the map is built as before.
- Undo and RestorePriorStored skip the check.

### Phase 2: Code Review — PASS

Issues: none blocking.
- Each new check is linear and runs before any hashed collection of the names.
- Refusal text is the shared `RequestNameLimits.Message`.
- No inline FQNs. scala-quality is clean.
- No dead code: the `RequestNameLimits` import left `ProposalStructureOps` along with its use.
- Ordinary behaviour is unchanged apart from two message-order changes, and both are deliberate improvements over orders that were never specified: OutputRowsQueryParsing's duplicate-filter message when two or more distinct pairs repeat, and DatasetSchemaMigration's sorted duplicates.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**`, `openspec/specs/**` or ApiRoutes change in the branch diff. No servers were started.

### Overall: PASS

### Non-blocking Suggestions

- **Mutation attribution.** M5-M17 were applied all together in one run. M10 (the whole draft-save check removed) masks M16 (only the trimmed forms removed): both turn the same "only once trimmed" test red, so M16 on its own was not shown. Reading the code, M16 alone would fail that test, because padded names hash apart as sent. For future cycles, apply single mutations where two of them share a test.
- **Parity, analyze stricter.** analyze-proposal checks ONE union across the static columns and all step configs, while validate and apply check each config on its own. A crafted proposal could therefore be accepted by apply and refused by analyze, for example 5 same-hash columns plus a rename of 4 more. Ordinary proposals are not affected, because nine same-hash names never occur by chance. The design could record this as intended.
- **Test strength.** `notRefusedForHash` on validate/apply only asserts the absence of the hash-code message, not the status. That is fine for a boundary test, but weaker than an explicit 200 where the fixture allows one.

### Follow-up candidates (not filed)

- **Security, Medium (suggested label).** Same-hash column names can still pile up ACROSS steps at run time. Each step config is limited to 8, but pipeline create, proposals and patch sets have no cap on step count. So, for example, 2,000 compute or rename steps each adding 8 same-hash columns give rows with 16,000 same-hash keys, which makes every per-row map operation quadratic. This is outside design D2's per-config decision, which the skeptic confirmed, so it is not a change request here. A possible bound is a request-wide union for pipeline create, proposals and patch sets, like the one analyze and draft preview now apply.
- **MINOR.** Stored legacy configs with same-hash rename or cast maps still cost per-row time on a run. This is the accepted residual in the design.
