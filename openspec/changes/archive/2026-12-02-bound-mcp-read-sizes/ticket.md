# HEL-1765: helio-mcp: workspace, list and row reads overflow the agent's output limit

## Description

Several read tools return too much to read inline, so agents parse saved files instead.

* `get_workspace_context` with `concise: true`: 178K chars (39 sources, 69 pipelines)
* `list_data_sources`: 86 to 87 KB
* `list_pipelines`: 57 KB
* `get_dataset_rows`: 63 KB for about 200 rows

**Impact:** slower runs, and agents work from partial reads.

**Fix direction:** small default page sizes, a lean mode (id, name, tag) for list tools, and paging or a hard size
cap on workspace context. The list and row tools already take `limit`/`offset`/`cursor`/`tag`, but agents didn't use
them, so the descriptions should point at them.

**Seen:** 8 days (Nov 10, 11, 12, 14, 15, 16, 17, 18).

**Related:** HEL-979 (workspace context unpaginated). HEL-865 and HEL-377 are done but don't keep this workspace under
the limit.

## Acceptance Criteria

Derived from the ticket and the driver brief (the ticket has no explicit AC list):

1. A measured fixture at the ticket's scale (~40 sources / ~70 pipelines / ~200 dataset rows) records each of the four
   tools' default response size at base, compared with the ticket's numbers.
2. With default arguments, each of `get_workspace_context` (both modes, and the `helio://workspace/context` resource),
   `list_data_sources`, `list_pipelines` and `get_dataset_rows` returns a response no larger than the response cap
   (design.md D1) on that fixture, and on any workspace: the cap is enforced, not just expected.
3. A response that is cut short (by page size or by the cap) says so in the response itself: a truncation marker plus
   exactly how to get the next page. Nothing is dropped silently; paging through every page returns every entity.
4. `list_data_sources` and `list_pipelines` offer a lean mode (id, name, tag, plus the type/status a caller needs to
   pick one) and page with `limit`/`offset`.
5. Tool descriptions point agents at limit/offset/cursor/tag/lean and say what a default call returns; every
   description stays within the 4096-char harness cap; existing description-length tests stay green.
6. Every default change is stated in the PR body.
7. No backend change (client-side bounding in helio-mcp); no file grown past ~400 lines.

## Premise validation

See `.concertino/runs/HEL-1765/evidence/premise-validation.md` (minor-staleness: `list_pipelines` takes no
limit/offset today).
