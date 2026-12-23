## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `13335ba7c653012d8b8fd2abc612fb5b9e62e268`. I resolved the base live with `resolve-review-base.sh` (origin/main): `c7a0af5c916a3242480075663b67e55d9300f3de`.

The diff touches backend `src/main` and `src/test`, openspec and the api-contract SKILL.md. It has no `frontend/`, `schemas/`, `e2e/` or `db/migration` change, so step 4 (UI) does not apply and I started no servers. I judged the whole change, not only round 1's CR.

### What I verified (with evidence)

**Round 1 CR1 (the rename-order spec could not fail): closed.**
- c8598a283 changes one test file, docs and runner outputs. It changes no `src/main` file (`git show --stat`).
- The new test is at `StepSameHashRoutesSpec.scala:101-116`. It renames the row `{a:1,e:2,k1:3,k3:4,k5:5}` with `a->e, e->b, k1->k2, k3->k4, k5->k6`.
- I folded it by hand:
  - Sorted order (a, e, ...) gives `{b:1,k2:3,k4:4,k6:5}`.
  - With `e` renamed before `a`, as in HashMap order, the result is `{b:2,e:1,k2:3,k4:4,k6:5}`, which is the literal the test expects.
  - The two orders differ, so an always-TreeMap decoder must fail the test.
- The committed raw outputs agree:
  - `order-spec-main.txt`: the unmodified code passes, 1/1, so the literal is main's behaviour.
  - `order-spec-mutation-stringMap.txt`: fails at :113 with the sorted-order row.
  - `order-spec-mutation-readStringMap.txt`: fails at :115 with the sorted-order row.
- Each mutation reddens its own decode path: the text decode reaches `StepCodecUtil.stringMap`, and the format read reaches `RequestNameLimits.readStringMap`. String hash codes and Scala's CHAMP HashMap iteration order are deterministic, so the test is stable.

**Fresh run at HEAD (mine).** Command, with the lane DB and the brief's caps:

`nice -n 19 sbt -J-Xmx3g "testOnly *SameHash* RequestNameLimitsSpec *AnalyzeWithAiDuplicateOrderSpec *RenameStep* *CastStep* *FormPanelSpec *DatasetSchemaMigrationSpec *OutputConfigValidationSpec *DraftDiffSpec *RestApiConfigSpec *PipelineShapeService*"`

- Result: exit 0, `Tests: succeeded 322, failed 0`, and hel1468-guard reports `failed=0 aborted=0`. The new order-dependent chain test ran and passed.
- Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2221/skeptic-final-2-specs.txt`.
- CPU per probe, all under the 600 ms budget. The unmodified code measured 1,730 to 5,470 ms (red runs).

| Probe | Best of 3 | Worst of 3 |
| -- | -- | -- |
| rename keys | 50 ms | |
| rename targets | 70 ms | |
| pipeline create | 30 ms | |
| stored GET | 40 ms | |
| headers | 130 ms | |
| parameters | 90 ms | |
| static | 80 ms | |
| schema edit | 80 ms | |
| preview config | 100 ms | |
| preview row | 70 ms | |
| analyze-proposal | 120 ms | |
| draft save | 290 ms | 620 ms |

**AC1 (site list and approach).**
- design.md D1-D7 and enumeration.md list the sites, each with refuse-or-TreeMap and the reason (D1 explains why it refuses rather than using HEL-2222's linear structures).
- I re-checked the request protocols myself. The only request `Map[String, String]` fields are REST `headers`/`parameters` (SourceConfigPayloads:45,55; PipelineProposalProtocol:59,63), and both get `NameKeyedMapFormat`.
- The draft-preview `lanes`/`sources` maps are capped at 8 each (DraftPreviewLimits:13-14).
- `zoomLevels` is read from DB rows only. The PATCH preferences route never takes it.
- Dataset row writes are positional (`Vector[Vector[JsValue]]`, DataSourceRowOps:30), so they are not name-keyed.
- No `convertTo[Map[` is left in `src/main`.

**AC2 (status, shape, no name).**
- There is one `RequestNameLimits.Message` (RequestNameLimits.scala:18-19). It quotes no name and does not start with the read-limit prefix.
- 422 statuses:
  - Through `rawConfigProblem`, which is called only from `StepConfigWritePolicy.ClientWrite`, PipelineCreatePreflight:164, ProposalStructureOps:164 and PipelineStepWrites:168 (the grep shows no other caller).
  - Shape expand: PipelineShapeService:57, matching its existing 422 for bad params.
- 400 everywhere else, via `ServiceError.BadRequest`, plus the PanelRoutes multipart `ErrorResponse`.
- Each family's spec asserts the status, the marker, and the absence of the names.

**AC3 (red first, then measured).**
- The red commits come before their fixes, with raw output: `red-run.txt`, `red-run-cycle2.txt` and `red-run-s3.txt` (round 1 verified the commit order).
- The after-numbers are measurements.md plus my own run above.

**AC4 (ordinary requests unchanged; 8/9).**
- `readStringMap`'s and `StepCodecUtil.stringMap`'s ordinary branches are the same `fields.map(...)` construction as before.
- `writeStringMap` differs only for a SortedMap.
- The order test now pins that equivalence and can fail.
- The 8/9 boundary specs pass (in my run).
- The evaluator's full 8-shard suite (14,552 passed) ran on this lane's code. Since then only test/docs changed and two main merges came in, and I confirmed both merges are disjoint from this lane's files.

**C1 (stored reads never refuse).**
- `toDomainStored` builds with `write = false`, which skips `namesProblem` (SourceConfigPayloads:190,211).
- `validateTuning` is reached only from request paths: SourceService:165 for a bare-url create, and RestEphemeral `from` for infer/test.
- Output `validate` runs only under `ValidateWrite`. Draft undo uses `RestorePriorStored` (DraftDiff:327).
- `DraftCallerNames` skips the check under `allowExplicitIds`.
- Form `validateConfig` is called from create, the create dry run and snapshot import, all of them caller-sent bodies.

**AC5.** SKILL.md gains one line with the per-family statuses. No `schemas/` file documents these error bodies.

**AC6.** There is no `db/migration` file in the diff.

**File length.**
- `FormPanel.scala` is 397 lines (base 389).
- `DraftDiff.scala` is 389 lines (base 396).
- Every other changed file is at or under 380 lines.

### Verdict: CONFIRM

### Non-blocking notes

- **Untracked report.** `evaluation-3.md` is untracked in the worktree (`git status`). Commit it with this report before delivery.
- **CPU probe headroom.** The draft-save probe's worst single run was 620 ms in my run, against the 600 ms budget. It passes because the test asserts the best of 3 (290 ms here). That leaves enough headroom, but this is the probe to watch on CI.
- **Follow-up candidates (not filed; the driver decides).**
  - Same-hash column names can build up across steps at run time. Label: security, Medium, Follow-up.
  - Residual from a legacy stored config. Label: MINOR.
