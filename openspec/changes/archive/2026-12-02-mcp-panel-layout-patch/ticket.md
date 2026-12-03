# HEL-1768: helio-mcp: moving one panel means rewriting the whole layout for every breakpoint

## Description

`update_dashboard_layout` needs the complete panel list for each breakpoint it writes (15 to 17 panels x 4
breakpoints in recent builds). Every panel create or delete bumps `layoutVersion`, which caused a 409 on Nov 17.

**Impact:** large, fragile layout writes on every build.

**Fix direction:** a move/resize tool with patch semantics: only the named panels change, others stay put, and the
new `layoutVersion` comes back.

**Seen:** 5 sessions on 3 days (Nov 10; Nov 13; Nov 17 x3).

**Related:** HEL-1553, HEL-730 (revisit per-breakpoint layout storage).

## Folded-in scope: HEL 1767 (owner pairing, 2026-12-02)

helio-mcp: new panels land at the bottom at a default size. Every new panel from `place_outputs` or
`create_content_panel` stacks in one column at the bottom at a default size (e.g. 4x5), too small for its content.
Impact: every build ends with a full layout pass. Fix direction: add `w`/`h` (and optionally "place after panel X") to
`create_content_panel`, which has none. Make the `place_outputs` and `create_content_panel` descriptions point at
`auto_layout_dashboard`, which agents didn't reach for. Related: HEL-1553, HEL-1312.

Delivered in ONE PR under HEL-1768. HEL 1767 is written without a hyphen in the PR title/body (the driver closes it
after its audit); the closing keyword applies to HEL-1768 only.

## Acceptance Criteria

1. A helio-mcp tool moves and/or resizes only the named panels on a dashboard: every panel not named keeps its stored
   position and size at every breakpoint, breakpoints not named are untouched, and the result carries the new
   `layoutVersion`.
2. The tool does not require the caller to hold a fresh `layoutVersion` or the full panel list. A concurrent layout
   edit is never silently overwritten: a 409 is either retried against fresh state (re-applying only the named
   changes, never re-sending a stale layout) within a small bound, or surfaced as `layout_conflict`; a concurrent change
   to a panel this call names is surfaced, never overwritten.
3. `create_content_panel` accepts optional `w`/`h` and sizes the created panel; the result carries the created panel
   and the current `layoutVersion`.
4. The `place_outputs` and `create_content_panel` descriptions point at `auto_layout_dashboard` (and the new move tool)
   for arranging panels. Every tool description stays within the 4096-character MCP cap; existing description tests
   and drift guards stay green.
5. No helio-mcp source file this change creates or grows exceeds ~400 lines.
