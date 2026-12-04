# HEL-1959: helio-mcp: trim tool descriptions over the 4096-character cap and guard every tool

## Description

origin_kind: followup
origin_ticket: HEL-1768

Eight helio-mcp tool descriptions are longer than Claude Code's 4096-character cap on tool descriptions, so clients may truncate them and agents miss the tail of the guidance. HEL-1768 measured them; it did not create or grow any of them.

| Tool | Characters |
| -- | -- |
| add_pipeline_step | 25,427 |
| propose_pipeline | 8,176 |
| apply_combined_proposal | 6,908 |
| analyze_pipeline_proposal | 6,747 |
| create_pipeline | 6,347 |
| update_output | 6,277 |
| add_output | 6,054 |
| apply_patch_set | 5,510 |

Owner ruling 2026-12-02: standalone, v0.10.

## Acceptance criteria

* Every registered helio-mcp tool description is at most 4096 characters.
* Guidance that is cut moves somewhere an agent can still reach it (for example `describe_step_type`, which HEL-1766 added for per-type step docs), not deleted.
* A test enumerates every registered tool and fails when any description passes the cap. A mutation that pads one description proves it.
* Concurrent description edits (HEL-1958) are merged without losing either change.

## Agent notes

Sizes come from the HEL-1768 lane (evidence: `.concertino/runs/HEL-1768/evidence/`). Re-measure from the registry before trimming; HEL-1312/HEL-1765/HEL-1768 have changed some descriptions since. Effort was triaged small (`ac_relevant=no`).

Re-measured at Setup on main 7856c18dc from the registered tool list (81 tools): the same eight tools, the same sizes. Evidence: `.concertino/runs/HEL-1959/evidence/premise-validation.md`.

## Driver brief (binding for this run)

- Re-measure from the REGISTERED tools; record the before table (every tool, characters) as evidence.
- Guidance cut must stay reachable via an existing tool or resource the server already exposes (e.g. `describe_step_type`); for each trimmed tool list where every moved paragraph now lives, and prove the destination returns it with a test that calls the destination (not a grep of source).
- Guard (red first): a test enumerating EVERY registered tool from the registry; commit its red run against the untrimmed tools before trimming; a padding mutation proves it failable. Name the unit (JS string length vs bytes) and justify it against Claude Code's limit.
- Behaviour must not change beyond description text: tool names, input schemas and handlers untouched; prove with a diffed JSON dump of the registry minus descriptions, before vs after.
- HEL-1958 (Backlog) also edits update_dashboard descriptions; say in the PR which descriptions changed so it can rebase.
- Build helio-mcp with its own scripts inside the worktree only. Never npm publish, push tags, handle a token, or deploy MCP. The published npm package and hosted connector change only on an owner release/deploy; say so in the PR.
- Run helio-mcp's own test suite, lint and typecheck in full; CI must be green.
