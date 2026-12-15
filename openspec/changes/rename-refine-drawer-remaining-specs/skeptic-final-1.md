## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 86566ec30b3d19ccec6dd4b0cba2d9c3d74f32b9 against the live base a894a79a178eb8407c91b28dc2d2ff9faaebc720.

### What I verified (with evidence)

- Scope: the diff touches only this change directory (17 files). `openspec/specs` is unchanged until archive, as planned.
- Before grep: `grep -rni drawer openspec/specs` gives 20 lines in 9 capabilities. The sorted result equals
  `evidence/grep-before.txt` line for line.
- Own archive probe (detached worktree of HEAD, removed afterwards), openspec 1.10.0: change strict validate rc 0;
  archive rc 0 with 7 modified, 0 added, 0 removed; `validate --specs --strict` 604 passed, 0 failed before and after.
- After grep in the probe: 13 lines, exactly design.md D3 (ask-ui 9, authoring-conversation-state 3,
  chat-message-rendering 1). Putting "refinement drawer" back into tier-gated-assistant-access raised it to 14, so the
  check can fail.
- Meaning: I read the full post-archive diff of the six specs. Only the D1 phrases and the D2 example change. The only
  extra is blank-line normalisation by the archive tool in `loading-state-pattern`. No SHALL, title, WHEN condition or
  THEN outcome changes.
- The renamed sentences are true of the code. `RefinementDialog.tsx` is a `BottomSheet` titled "Refine with AI". Its
  default error copy is the server's message. Its `Spinner` is inside the submit button, so "progress indicator" is
  right and "progress row" would be false.
- D2: `isOverlayOpen` in `shortcuts.ts` says Refine is a native `dialog[open]`. `MobileNavSheet.tsx:207` is the only
  non-test element that sets `aria-modal`. A literal rename would be false; the kept example is true and sufficient.
- D3: `AskDrawer.tsx` exists and is mounted at `App.tsx:271`. `AuthoringChatDrawer.tsx` was deleted by cf2fce39a
  (HEL-666). Those 4 lines are stale, but they are not about Refine, and design.md says so.
- D4: my own sweep of frontend, backend, schemas, helio-mcp, e2e and DESIGN.md finds no present-tense Refine "drawer"
  text missing from the list. The rest is former-name text, the ask drawer or `AuthoringChatDrawer`.
- HEL-2066's archived design D2 supports the approach: MODIFIED is refused only when a scenario title is dropped, and
  no title changes here.
- HEL-2043 (local branch at cbed67948, not pushed): its deltas touch assistant-proposal-outcomes,
  chat-message-rendering and proposal-review-summary, and it changes no live spec file. No capability is shared.
  `git merge-tree` of the two heads is clean. Its removal of a chat-message-rendering requirement is confirmed.

### Acceptance criteria

1. Refine mentions renamed, strict validate clean: met (7 of 7; one by dropping a false example, with the reason in D2).
2. Kept mentions listed with reasons: met (D3, 13 of 13).
3. HEL-2066 read first: met (D1 cites its finding, and the finding is correct).
4. Grep before and after recorded: met (`grep-before.txt`, `archive-probe.txt`); both reproduced.

### Verdict: CONFIRM

### Non-blocking notes

- Delivery: raise the follow-up triage that D3 and D4 promise, and record the after grep again on the real archive.
- If HEL-2043 merges first, the after grep is expected to be 12 lines, not 13, because it removes the
  chat-message-rendering line. Do not read that as drift.
