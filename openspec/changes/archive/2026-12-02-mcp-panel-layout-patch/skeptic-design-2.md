## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 89dc47139079a4386b635c859ada990ceb1ae1b5. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- **Round-1 CR1 (silent drop of unknown or deleted ids) is addressed.** D2 now requires every named `panelId` to be a
  live panel (`getDashboard`'s `panels`), with an error naming the id and no PATCH. It also adds a post-write check:
  every named item must appear in the returned layout with the requested fields, and a mismatch is an error. The spec
  adds the requirement text and the "Unknown or deleted panel id" scenario. Task 2.1 names both checks, and task 4.3
  probes the unknown id live. I re-checked the premise in `LayoutPolicy.scala`:
  - `resolveOnLive` → `onlyPanels(patch, panelIds)` (lines 80-109) drops non-live items. The fix is warranted.
  - Line 9 reads "Never clamps or reflows caller input", and `merge` keeps stored-identical breakpoints. So the
    post-write equality check cannot report a false mismatch on a successful write.
- **Round-1 CR2 (misleading conflict wording) is addressed.** D3 specifies a result specific to move_panels:
  `reason` (`named_panel_changed` | `attempts_exhausted` | `version_mismatch`), `changedPanelIds`, `attempts`,
  `currentLayoutVersion`, `dashboard` and a `nextStep` telling the agent to re-plan and call move_panels again. The
  spec scenario says that `nextStep` "does not say the write was not retried", and tests assert reason, attempts and
  nextStep. For comparison, the current `layoutConflictResult` wording is at `layoutConflict.ts:59-61`.
- **CAS soundness of D1/D3 against the tree.**
  - `withLayoutConflict` (`helioApi/dashboards.ts:224-243`) maps a 409 that carries a `dashboard` to
    `HelioLayoutConflictError.current`.
  - D2 requires every PATCH to carry the base version, which prevents the backend's own retry from merging a stale
    whole breakpoint.
  - The guard compares each named panel's item in each named breakpoint, previous base against the conflict's
    current layout. That catches a concurrent move, resize or delete of a named panel. V122's strip removes the
    item, so a concurrent delete shows up as a removed item.
  - Changes to unnamed panels come forward in the fresh base.
- **Tool name is free.** `grep move_panels helio-mcp/src` finds nothing, so there is no collision. `server.test.ts`
  EXPECTED_TOOL_NAMES will force the registration update.
- **The MODIFIED requirement header matches the live spec exactly.**
  `openspec/specs/mcp-panel-composition-tools/spec.md:115` reads "MCP layout tools surface a layout conflict without
  retrying". The delta keeps both existing scenarios.
- **D5 follows an existing pattern.** The `place_outputs` pack (`placementsHandlers.ts:54-88`) already does
  create → `autoLayoutDashboard` with no precondition → `layoutVersion` replaced, and a 409 becomes
  `PlaceOutputsPackConflictError` naming the created ids. `createContentPanelHandler` (lines 90-102) is a one-line
  passthrough today, so the extension is straightforward and small.
- **AC trace.** Each acceptance criterion maps to at least one spec requirement and task:

  | AC | Spec requirements | Tasks |
  |---|---|---|
  | AC1 | requirement 1 with its scenarios | 2.1 / 2.2 |
  | AC2 | requirement 2 with four scenarios | 2.1, 1.2 mutations |
  | AC3 | requirement 3 | 3.1 |
  | AC4 | requirement 4 | 2.4 / 3.2, plus a 4096 test over every registered tool |
  | AC5 | — | D7 split, 4.2 |

  I found no uncovered acceptance criterion and no scope drift. "Place after panel X" is an explicit non-goal, which
  the ticket's "optionally" wording allows.
- **No placeholders.** There are no TODO or TBD markers. Types and bounds are specified: positive ints, the
  `w`/`h` default of 4, 3 attempts, and default breakpoint `lg`.

### Verdict: CONFIRM

### Non-blocking notes

1. **The live-panel check on retry attempts cannot run as written.** D2 says the live-panel check is "checked on every
   attempt's base". But a retry's base is the 409 body's `dashboard` (a `DashboardResponse`), which carries no
   `panels`. The implementer should do one of these:
   - re-read panels on a retry, or
   - rely on the same-panel guard plus the post-write check for the retry case.

   With the second option, a concurrent delete of a named panel that had no item in the named breakpoint passes the
   guard. The backend then drops it, and the post-write check reports it, so the result is never silent. State which
   option you chose in a code comment. Neither option weakens AC1 or AC2.
2. **The MODIFIED requirement contradicts the move_panels nextStep.** The modified requirement still says every tool
   "SHALL tell the agent to ... call again with that version", while move_panels' nextStep says the version is
   optional. Consider extending the exception sentence to cover the move_panels conflict wording, so the spec does
   not contradict itself.
3. **create_content_panel's pack conflict has no test scenario.** It reuses `PlaceOutputsPackConflictError`, whose
   nextStep ("call again with expectedLayoutVersion ... not retried") is accurate there, because the pack is never
   retried. A spec scenario for that conflict would round out the sizing requirement. Task 3.1 already covers it in
   code.
