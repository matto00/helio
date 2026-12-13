## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD cc0759b531f02583d24e99cdf39cf447517a3791 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ... branch=bug/phone-empty-folder-width/HEL-2106`.
- **Ticket AC allows D1**: ticket.md AC 1 says "unless the design decides an empty folder header still needs the wide
  layout. If so, design.md says why." design.md D1 states the reasons. AC 2 (red first; existing geometry kept) is
  covered by D3 (mutation red) and tasks 1.3, 3.1.
- **Class decision keys off folder count**: `SourceListTable.tsx:141-143` adds `source-list-table--foldered` when
  `folderState.folders.length > 0`. The 840 px rule is `SourceListTable.css:28-32` under `max-width: 640px`. Matches design.
- **Empty folders still render a header and enable Move to**: `FolderedTableBodies.tsx:46` sets
  `canMove = folderState !== undefined && folders.length > 0`; lines 99-133 render a header row for every folder,
  whatever `inFolder.length` is. So an empty folder is a real header and a move/drop target, as D1(a)/(b) claim.
- **Pin mechanism**: `FolderedTableBodies.css:19-25` `.folder-table__pin { position: sticky; left: 0; width: 100cqi }`.
  This supports the design's reasoning that the pin needs the table itself wider than the scroller.
- **Existing requirement covers every header**: `openspec/specs/resource-folders/spec.md:120-138`, "Folder headers stay
  reachable at phone width", applies to "each folder header" with no exception for empty folders. So keying the rule
  off "a folder holds an item" would break an existing requirement. D1(a) is grounded.
- **Scope narrowed to sources**: the 840 px rule is the only folder-keyed width. Connectors have an unconditional
  `min-width: 880px` (`ConnectorsPage.css:42`). Pipelines 700 px is a measured base asserted by
  `e2e/hel2078-overview-widths.spec.ts:149-155`, and that spec's "each table keeps its base geometry" (line 162) is the
  no-folder guard that task 3.1 re-runs unchanged.
- **Probe evidence (claim)**: read `.concertino/runs/HEL-2106/evidence/planning-probe-measurements.md`. Its numbers are
  consistent with the code. Row heights of 71 vs 53 with the rule removed fit `canMove` adding "Move to", and the
  name moving 41-44 px past the left edge at scroll end fits the sticky pin running out of room. I did not re-run it.
  The e2e guard in task 1.2/1.3 re-measures exactly this under the mutation, so the execution phase reproduces it.
- **Existing jest guards**: `SourceListTable.folders.test.tsx:95-106` already has "has folders ⇒ foldered" (Finance
  folder with items) and "no folders ⇒ not foldered". The new all-empty case (task 1.1) is the missing discriminating
  case, because the existing foldered case passes under the D3 mutation.
- **Placeholders/contradictions**: none found. Proposal, design, tasks and spec delta agree: comments-only production
  change plus guards, sources only.
- **`openspec validate --strict`**: two WARNINGs only (task numbering, see notes). Exit 0. The repo's pre-commit
  `check:openspec` (`scripts/check-openspec-hygiene.mjs`) does not run strict validate.

### Verdict: CONFIRM

### Non-blocking notes

1. **Make the e2e red show the pin failing, not only the width.** Under the D3 mutation, the `offsetWidth >= 840`
   assertion fails trivially. If it comes first and hard-fails, the committed red output never shows the
   pinned-header assertion failing, and the pinned header is D1's actual justification. Assert the scroll-start/end
   header x positions before the width (or use `expect.soft` for both). Then the `.txt` red evidence shows the header
   drifting (the probe's -17/-20 px) at 375 and 390 px.
2. `tasks.md`: "### Frontend" with tasks 2.1/2.2 sits under group 1. Make it `## 2. Frontend`; `openspec validate
   --strict` warns on it.
3. Spec delta scenario 3 ("No folders keeps the no-folder geometry") is already enforced by
   `hel2078-overview-widths.spec.ts:162`. Task 3.1 covers it, so no new test is needed. Just cite that spec as the
   scenario's guard in the archive.
