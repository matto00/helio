## Evaluation Report — Cycle 3 (evaluation-3.md)

I reviewed HEAD `13335ba7c653012d8b8fd2abc612fb5b9e62e268` against base `c7a0af5c916a3242480075663b67e55d9300f3de`, which resolve-review-base.sh resolved live. Two commits are new since evaluation-2 (49162a284):
- c8598a283 rewrites the rename-order spec, answering skeptic-final-1 CR1.
- 13335ba7c merges origin/main, bringing HEL-518. That merge passes through d4806fd1d, an earlier merge that brought HEL-2218.

### Claims checked

- **c8598a283 is test and docs only.** `git show --name-only` lists no `src/main` file: one test file, design.md, mutations.md, four order-spec runner outputs and skeptic-final-1.md. **Verified.**
- **The new spec can fail.**
  - The chain `a->e, e->b` depends on order. In HashMap order (`e, k5, a, k1, k3`) it gives `{b:2, e:1, k2:3, k4:4, k6:5}`. In sorted order it gives `{b:1, k2:3, k4:4, k6:5}`.
  - The expected row is a literal, not something recomputed. `order-spec-main.txt`, a run on the unmodified ed3de9e81 in a detached scratch worktree, shows it passing there (1/1). So the literal is main's behaviour.
  - The spec asserts through both decode paths:
    - `RenameConfig.decode`: compactPrint, then parse into TreeMap fields, then `StepCodecUtil.stringMap`. This is the wire path.
    - `RenameConfig.format.read`: `RequestNameLimits.readStringMap`.
  - **Verified.**
- **The two mutations were applied one at a time.**
  - `order-spec-mutation-stringMap.txt` fails at StepSameHashRoutesSpec.scala:113 (the text decode).
  - `order-spec-mutation-readStringMap.txt` fails at :115 (the format read).
  - Both failures show the sorted-order row `{k2:3, k6:5, b:1, k4:4}` against main's literal. Each mutation reddens its own path. Under C1, this pins "ordinary decodes keep today's map construction". **Verified.**
- **The scratch worktree was removed.** `git worktree list` shows no `main-wt` straggler.
- **design.md note.** It records that analyze-proposal's union check is intentionally stricter. That answers evaluation-2's non-blocking parity note.
- **The HEL-518 merge does not overlap this change.** It changes `domain/connectors/RestRowShape.scala`, the connectors README, two specs and openspec archive and spec files. None of these is a file this lane changes. HEL-2218, from the earlier merge, is likewise disjoint: it touches BigQuery and RestPaged files only (skeptic-final-1 checked this, and I confirmed the file lists).
- **Hook skips are disclosed.** c8598a283 records its `-n` and the reason (CON-313). The merge commit's body is empty, but it brings no lane code.

### Fresh gate evidence (my own runs at 13335ba7c)

**Re-run scope.** A full 8-shard backend re-run is not warranted. The merges are disjoint from this change, and evaluation-2's full suite (14,552 passed, 0 failed) ran at 49162a284 on this lane's code, which has not changed since. What was warranted is a targeted run covering the lane's specs plus the areas HEL-518 touches:

```
nice -n 19 sbt -J-Xmx3g 'testOnly *SameHash* com.helio.domain.engine.RequestNameLimitsSpec *AnalyzeWithAiDuplicateOrderSpec *RestRowShape* *GoogleSheets* *SourceReadLimits* *RenameStep* *CastStep*'
```

- **Result:** exit 0, 44 suites, **363 succeeded, 0 failed**, and the hel1468-guard reports `failed=0 aborted=0`. The new order-dependent chain test ran and passed.
- **Raw output:** `/home/matt/Development/helio/.concertino/scratch/HEL-2221/eval3-targeted.txt`.
- **Hook checks:** `check:scala-quality`, `check:openspec` and `format:check` pass.

### Phase 1: Spec Review — PASS

Issues: none. The C1 constraint is now pinned by a test that can fail, which closes skeptic-final-1 CR1. Nothing in `src/main` changed this cycle.

### Phase 2: Code Review — PASS

Issues: none.

### Phase 3: UI Review — N/A

No `frontend/**`, `schemas/**`, `openspec/specs/**` or ApiRoutes change from this lane. `openspec/specs/google-sheets-source` and `bigquery-connector` arrived through the main merges, not from this lane. I started no servers.

### Overall: PASS

### Non-blocking Suggestions

- In-memory input for the format-read assertion. The second assertion builds its `JsObject` from a HashMap in memory, not from parsed text. That is fine, because `readStringMap`'s ordinary branch rebuilds a HashMap either way. Parsing the same text there too would mirror the wire input exactly.

### Follow-up candidates (not filed)

The same two candidates as evaluation-2:
- **Security, Medium:** same-hash column names can build up across steps at run time. There is no step-count cap on pipeline create, proposals or patch sets.
- **MINOR:** the stored legacy config residual.
