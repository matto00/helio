## Why

When the refinement host/TLS gate (HEL-2007) refuses an inline source root twice, the drawer shows the refusal verbatim
in the `422`. That text was written for two readers at once (the model's repair prompt and the user) and talks about
"the user" in the third person, names the refused `host:port` (a host the model chose, possibly from injected
grounding, which the text then invites the user to paste), and opens with a JSON path (`edits[0].roots[0]:`).

## What Changes

- `RefinementPatchSetGate` returns a refusal with two texts: a model text (today's wording role: JSON path,
  `host:port`, how to repair the patch set) and a user text in the second person that names no host, path, query,
  credential or database and no JSON path.
- `RefinementService` sends the model text in the one repair round and, when the repaired set is refused again,
  answers the `422` InvalidProposal error with the user text. Other preview failures keep one text for both.
- The three user texts (REST host, SQL host, SQL TLS consent) live in one shared seam fixture that the backend specs
  and the drawer's jest test both read.
- HEL-2090's wired `422` assertion flips from "includes `host:port`" to "excludes it"; its database/user/password
  absence checks stay.

## Capabilities

### New Capabilities

### Modified Capabilities
- `conversational-refinement`: the refused-root requirement now separates the model's repair text from the
  user-facing `422` text, which is second person and names no host.

## Non-goals

- No change to which roots are refused, the consent detector, the repair-round count or the drawer's own copy.
- No change to the assistant's own (`test_connection`) refusal messages.

## Impact

- `backend/src/main/scala/com/helio/services/patchsets/RefinementPatchSetGate.scala`, `RefinementService.scala`.
- `RefinementPatchSetGateSpec`, `RefinementHostGateSpec`, `RefinementWiredHostGateSpec`.
- `frontend/src/features/dashboards/ui/RefinementDialog*.test.tsx`; new `shared-test-fixtures/refinement-refusal/`.
- helio-mcp's refinement tool forwards the same `422` body, so an external caller now gets the user text too.
