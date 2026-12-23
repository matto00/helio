# HEL-2238: Pipeline create inside an apply parses each wide root schema twice, uncharged

## Description

`PipelineCreateWrites.scala:104` and `:174` (both `dataSourceRepo.findByIdOwned`) parse each root source's stored `inferred_schema` twice inside every apply: once for create validation and once for the root lookup. Neither parse is charged to the schema unit or the rows pool, so a Sleeper-sized apply can still peak at about 389.8 MiB, above the 352 MiB pool, through this path.

Follow-up from HEL-2215 (PR #1563), measured there on the Sleeper reply (656,710 columns). Evidence: the archived change `openspec/changes/archive/2026-12-22-bound-wide-reply-schema-memory/` (measurements.md).

Priority High. Labels: Bug, Follow-up. origin_kind: followup, origin_ticket: HEL-2215.

## Acceptance Criteria

- Done when: the apply path reads what it needs from these roots without an uncharged full schema parse (or charges it), with a heap proof at the HEL-2215 test heap.

## Premise validation (orchestrator, against main 44937da21)

- `:104` (`checkRootsReadOnly`) uses only existence/ownership. `findByIdOwned` (`DataSourceReadOps.scala:122`) maps the whole row with `rowToDomain`, parsing the stored schema.
- `:174` (`lookupOwnedRoots`) runs only on the transactional create path (steps or outputs non-empty). On the simple path the second load is `PipelineWriteOps.scala:61` (`PipelineRepository.create` calls `findByIdOwned` again). Both paths parse each existing root twice.
- The transactional path genuinely needs each root's `inferredSchema` (`PipelineCreateTransaction.scala:62`, output node schemas). The simple path does not.
- 389.8 MiB is HEL-2215's measurement of the pre-D8 run root read (`design.md:39`), cited as "the same cost" for this path; not measured on create itself.

## Driver brief (claims to verify; constraints binding)

Source: `.concertino/scratch/driver/prompts/p2238.txt` in the main checkout. Fix shape is ours to choose with evidence; do not loosen any HEL-2215 limit or pool size; check every other apply-path caller that loads a root DataSource, fix those on this ticket's path and report the rest; no migration without asking first; keep to the create/apply path and name every shared HEL-2215 helper changed (HEL-2239/HEL-2240 overlap); avoid HEL-2227 and HEL-564 files.
