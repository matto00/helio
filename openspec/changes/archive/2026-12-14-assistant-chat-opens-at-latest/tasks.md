## Standing Constraints

- [C1] Every behaviour acceptance criterion is proven by a test that is red on current code through the real defect path (AC3 through a stubbed converse round trip in e2e, never only a hook-level test); a test that a do-nothing implementation already passes is labelled a guard, with the mutation that turns it red recorded.

## 1. Probe (no fix yet)

- [x] 1.1 Start lane servers on the lane-private DB (helio_hel2039) and reproduce in the running app at 1280x800 and 390x844 with a long stubbed transcript; record for each candidate in design.md (timing, late growth, rest target vs nav, container mismatch) the measured evidence in `probe.md` (this change dir), and name the confirmed root cause(s)
- [x] 1.2 If the probe contradicts a design decision, stop and report it before implementing

## 2. Red first

- [x] 2.1 Write `e2e/hel2039-chat-opens-at-latest.spec.ts` per design.md D5: desktop open, equal-length switch, late growth while pinned, new turn via a held-then-fulfilled stubbed converse route both scrolled up (scrollTop unchanged) and at the bottom (new last message and composer in view), phone 375/430 both themes (last message in view and Send-button `elementFromPoint`)
- [x] 2.2 Write the `useStickToBottom` unit tests per design.md D4 against a stub hook that does nothing, including the not-overflowing-at-open container case, the growth-between-write-and-scroll-event case and the shrink-then-regrow case; label guards with their mutations
- [x] 2.3 Run both red on current code and commit the red output as `red-e2e.txt` / `red-jest.txt` in the change dir before any implementation; the scrolled-up new-turn e2e case must be among the failures; record red/green on main per case, labelling any green-on-main case a guard (design.md D5)

## 3. Implement

- [x] 3.1 Add `frontend/src/features/assistant/hooks/useStickToBottom.ts` per design.md D2
- [x] 3.2 Use it in `ActiveConversationPanel.tsx`, removing the one-shot anchor scroll effect and the anchor div
- [x] 3.3 Check no touched file grows past ~400 lines (split in this change if it does)

## 4. Verify

- [x] 4.1 Unit tests green, each with a recorded mutation that turns it red
- [x] 4.2 e2e spec green; existing assistant specs (hel665-message-composer, hel666-single-assistant-entry, hel2038-converse-cutoff-recovery) and ActiveConversationPanel/ChatPage/QuickLauncher jest suites still green
- [x] 4.3 Measure in the running app, both themes, desktop and phone (375/430), from rendered geometry; record in `verification.md`
- [x] 4.4 lint, typecheck, format:check clean
