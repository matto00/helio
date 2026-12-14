## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `eb07ba3462313023c4de6ccf3b36dd5d5284e2d5` (the cycle 2 commit is eb07ba346). The base is unchanged
(`00b548cf4`). The CSS fix is unchanged since cycle 1, so the root-cause and UI findings of evaluation-1.md still hold.
This cycle re-verifies the test changes.

### Phase 1: Spec Review — PASS

- AC1 is met; see evaluation-1.md.
- AC2 is now met. The red run is deterministic (see the mutation results below), and the spec is green with the fix.
- Task 2.2 is now done as the plan states: all four assertions were mutated, and measurements.md records the results.
- measurements.md now explains the 268 px width and the `/chat` card overflow.
- No scope change. The commit also adds evaluation-1.md, the cycle 1 report, which is a change-dir artifact.

### Phase 2: Code Review — PASS

**Gates, run by me in WORKTREE_PATH:**
- `npm run lint`: exit 0.
- `npm run format:check`: exit 0.
- `npm test`: exit 0. Root suite 1377 tests passed; frontend suite 12242 passed.
- `npm --prefix frontend run build`: exit 0.
- The new spec run in full: 9/9 passed.

**Cycle 1 change requests, each verified independently.** I ran the mutations on a fresh copy of the new spec, with mutation CSS injected through a `beforeEach` hook. That copy is persisted, see Evidence.

1. **Picker-visible wait (CR1).** `openLauncher` and the `/chat` test now wait for `.model-picker`. With the fix reverted and `--repeat-each=3`, 18 tests failed and 9 passed:
   - All four 375 and 390 px launcher tests failed in every repeat, including **390 light, 3 of 3**. Each failure was Send's right edge at 400 against a clip edge of 355 or 370.
   - Both `/chat` tests failed in every repeat (6 of 6). Send's right edge was 384, outside the card.
   - The 768 px tests and the 1280 px test passed. They are guards and are labelled as such.
2. **1280 px box read after the picker wait (CR2).** With `.message-composer__actions{flex-direction:column}` the test now fails on "vertical overlap of picker and Send". In cycle 1 the same mutation passed.
3. **red-run-main.txt (CR3).** Its contents match my independent revert run: all eight 375 and 390 px launcher runs plus the `/chat` runs fail.
4. **Mutations recorded (CR4):**
   - With `.message-composer__submit{height:32px;min-height:0}`, the "44 px touch target" assertion is red in all 8 phone tests. The 1280 px test stays green.
   - With a `::after` overlay on the action row, elementFromPoint is red at 390 px on both surfaces and in both themes.

The `/chat` card assertion is an improvement beyond what was asked. It makes `/chat` red on main, not just a guard.

No [mechanical] violations under CONTRIBUTING.md or DESIGN.md. The CSS fix is unchanged.

### Phase 3: UI Review — PASS

The CSS is unchanged since cycle 1. evaluation-1.md's breakpoint, theme and console results stand: Send fits at 320,
375, 390, 768, 1100 and 1440 px in both themes, and picker and Send share a row on desktop. This cycle the e2e passed
again against the live servers. The servers were started with start-servers.sh and stopped with stop-servers.sh.

### Overall: PASS

### Non-blocking Suggestions

- `e2e/hel2063-quick-launcher-send-fit.spec.ts`, `expectSendWhole`: the third check's failure message says
  "inside dialog". For `/chat` the container is `.active-conversation-panel`, so the message names the wrong element
  there. Consider renaming it to "inside container", or passing a label.

### Evidence (persisted)

- `/home/matt/Development/helio/.concertino/runs/HEL-2063/evidence/.concertino/scratch/HEL-2063/eval/mut2.evalspec.ts`:
  the cycle 2 spec copy with the mutation hook.
- Cycle 1 screenshots: see evaluation-1.md.

The claims in this report rest on test outcomes and measured boxes, not on file timestamps.
