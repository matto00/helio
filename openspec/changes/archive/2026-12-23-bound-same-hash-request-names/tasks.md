## Standing Constraints

- [C1] Same-hash name checks run only on client-write/request paths (first in `rawConfigProblem`, never in `validateRawConfig` or any stored read); stored reads never refuse (duplicate step is a write and refuses, HEL-1476 D1), and ordinary decodes keep today's map construction (TreeMap only when `tooManySameHash` is true).

## 1. ### Backend: verify and reproduce (red first, before any implementation code)

- [x] 1.1 Re-derive the D5 site table: confirm each file:line and route, the `rawConfigProblem`/ClientWrite choke point and its callers, D6's step-count caps, D7's classifier prefix; record in `enumeration.md` in the change dir and report any site missing from D5
- [x] 1.2 Write the probe specs (D8) with 16,000 same-hash names for classes A, B and C, draft-preview step configs, static dataset create, draft-save client ids, a stored config read through GET (analyze, run and undo of a stored config are NOT probed: the stored-config residual in design.md Risks and measurements.md; no bucket-sharing variant for the D4 sites either, their change is behaviour-preserving and pinned by mutation), plus the cycle 2 probes (analyze-proposal client ids, draft-save client ids); run on the unmodified tree; commit the raw runner output as `red-run.txt` (cycle 1) and `red-run-cycle2.txt` (cycle 2)
- [x] 1.3 Write the boundary and refusal route specs (8 accepted, 9 refused, the D7 status per route with `ErrorResponse`, no name in the body) per family, including rename targets, aggregate `groupBy` names/aliases, duplicate of a legacy step (422) and draft-save client ids, plus the rename chain-and-swap order spec; run them red and commit the raw output with 1.2's

## 2. ### Backend: refuse on write (D2, D7)

- [x] 2.1 Add the request same-hash message constant (D7) without the `HeaderSameHashPrefix` prefix
- [x] 2.2 Step configs: one union of every object key and string leaf, checked first in `PipelineStep.rawConfigProblem` (ClientWrite only)
- [x] 2.3 Draft-preview step configs: the same check in DraftPreviewStepDecoder before `domainOf`, via its inline `ServiceError.BadRequest`
- [x] 2.4 REST source configs and proposal inline sources: check `headers`, `parameters` and `fieldOverrides` names at every source write/validate path
- [x] 2.5 Static dataset create (`validateStatic`/`createStatic`, proposal dry run) and dataset schema edit
- [x] 2.6 Output `fieldMapping`, form panel config and multipart part names, shape params
- [x] 2.7 Draft-preview frames: refuse a row object whose keys exceed the limit, via `bad()`
- [x] 2.8 Client ids (D6): add the check for proposals, pipeline create and draft save; replace DraftDiff:163's `groupBy` per D4

## 3. ### Backend: decoders and name lists that do not degrade (D3, D4)

- [x] 3.1 One shared helper: build a `TreeMap` only when `tooManySameHash(keys)`, else today's construction; use it in the REST config formats, PipelineProposalProtocol, `StepCodecUtil.stringMap` and ColumnSchemaInference; encoded JSON unchanged
- [x] 3.2 Replace `distinct`/`groupBy`/`mutable.*` over request or config names at the D4 sites with `DistinctNames.of` or `java.util` collections, same results and order
- [x] 3.3 ColumnSchemaInference's per-field `Vector.contains` becomes one set lookup

## 4. ### Backend: contract

- [x] 4.1 helio-api-contract SKILL.md: one line for the new refusal; `schemas/` only if an affected route documents errors there

## 5. ### Tests

- [x] 5.1 Re-run 1.2's probes and 1.3's specs green; record the after measurements in `measurements.md` beside the red ones
- [x] 5.2 Mutation runs: drop each family's check and the TreeMap branch of the helper and show the matching spec goes red; record in `mutations.md` (cycle 1: M1-M4; cycle 2: M5-M17, one per remaining family)
- [x] 5.3 Run the existing route specs for sources, steps, outputs, datasets, panels, drafts, proposals and patch sets unchanged; then the backend suite in shards under the Bash timeout
- [x] 5.4 Keep every file this change creates or grows under ~400 lines (split in this change otherwise)
