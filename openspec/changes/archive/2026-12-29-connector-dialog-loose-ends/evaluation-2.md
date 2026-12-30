## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `18d9e43b1394d3c25054a26cb2dfa1c368f07663`, the difference from `5a8c2823b` and the two change requests of
evaluation-1. Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2323/evidence/eval2/`.

### Phase 1: Spec Review — PASS

- Change request 1, "not set up" said once: done as suggested.
- Change request 2, D5 in `design.md`: now describes every origin asked for and the condition on the stored address, as the code does. D1
  names the new behaviour too.
- `CONTRIBUTING.md` step 5 reads well now and says the same rule.

Issues: none.

### Phase 2: Code Review — PASS

- The executor's lint, typecheck, format, test-rules and connectors and sources jest logs are for this commit and were reused (147 suites,
  1405 tests). Backend code did not change since evaluation 1, whose backend log covers it.
- Own spot check: `npm --prefix frontend run build` passes (`gate-records/`, name `frontend-build`).
- The three new jest cases were red before the fix (`red-run/jest-not-set-up.txt`: 3 failed, 6 passed); two mutations are recorded. The
  second red commit used `-n`; it is disclosed with its reason.
- Not run by me and still due on the final code: the full backend suite.

Issues: none.

### Phase 3: UI Review — PASS

On a server started without the two addresses, both themes, 1280 and 390 px:

| Connector | Sentence | Buttons for the sign-in | Focus on opening |
| --- | --- | --- | --- |
| Ready, signed out | once | none | dialog title |
| Ready, signed in | once | Disconnect | dialog title |
| Pending | once | none | dialog title |

- **Focus is never lost.** Sign in clicked, by keyboard, before the address answered: focus moves to the sentence that replaces the button.
  The address answering while focus rests on Sign in: the same. Disconnect pressed: it works, and focus moves to the sentence.
- **Screen reader** (read from the accessibility tree and the live regions, not with a real reader). For a ready Connector the sentence is
  in the "Sign-in" group and in a polite live region, so it is announced when it arrives. For a signed-in one the region changes a second
  time when Disconnect appears. For a pending Connector the sentence is plain text in reading order after Base URL, as in the Add form; it
  is not announced by itself.
- The only console entries are the browser's own lines for the expected 503 answers.

Issues: none.

### Overall: PASS

### Seen, no change asked

- On such a server a signed-in Connector no longer shows "Signed in since ..." when the dialog opens; Disconnect is the only sign of it.
  Main shows that text until "Sign in again" is clicked. The sign-in still works for reads. Nothing is lost, and the case is rare.
- When both the sign-in state and the redirect address cannot be read, the dialog has two buttons named "Retry", each below its own
  sentence. I met it once, when my script ran into the request limit. Main has one, because it does not read the address there.
