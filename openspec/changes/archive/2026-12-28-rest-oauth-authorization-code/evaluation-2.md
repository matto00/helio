## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit: `6ea876234013371f38ef3355a096a99fd16ceba4`, base `6240aa146` (resolved live). This cycle reviews the diff since `79b035f27`; what evaluation 1 found covered is unchanged.

### Phase 1: Spec Review — PASS

Issues: none. `design.md` now records the `;` separator, `unavailable` for the token URL, the ten-year cap, and the renames, `NotSetUp` and the scheduled submit under "As built". The code's cap is `3650.days`, and a test pins it.

### Phase 2: Code Review — PASS

**Change requests of evaluation 1**

| # | Result |
| --- | --- |
| 1. Binding | `SignInBindingSpec` changes each part alone, and a re-key to another base URL is tested on the assembled API. I repeated my check in a separate checkout: with the binding reduced to the client ID, 5 committed tests fail (four in the new spec, and the re-key case) and 61 pass. Evidence: `eval2-mutation.txt`. |
| 2. Change to `none` | Tested with a grant, an open state and token rows. Mutation 19 turns it red. |
| 3. Connectors page | `ConnectorsPage.signIn.test.tsx` renders the real page. Mutation 20 turns all three tests red. |
| 4. `design.md` | Done, see Phase 1. |

Mutations 15 to 20: I read each log; each shows the failing test its name promises.

**Gates.** The records for this commit's code were read, not repeated, and I compared six logs (lint, frontend types, format, checks, jest, changed backend specs) with their recorded hashes. Lint, frontend, e2e and MCP types, format, the check scripts, the frontend build and jest (1,445 + 14,255 tests) passed, and so did the three changed backend specs (40 tests).
There is no full backend suite on this commit, by the orchestrator's plan: it runs once on the code merged with main. The change to backend main code here is one constant, three import spaces and a moved value.

The suggestions of evaluation 1 were taken, except the refused create below the fold on a phone.

### Phase 3: UI Review — PASS

- On the real backend without `HELIO_API_URL`, "Sign in" on an existing connector now shows the "not set up" text with both settings. It uses the panel's own text paragraph, whose look was checked in both themes last time. No overflow at 1100, 768 and 390 px.
- The text for an address the app will not follow cannot be reached in the running app: the server refuses such an address at create and at start. The jest test forces it, and it uses the shared error banner. That is enough.
- No error from the app; the only console lines are the browser's own for the expected `503`.

### Overall: PASS

### Non-blocking Suggestions

- On a server that lost its setting, "Sign in again" on a signed-in connector replaces the panel with the "not set up" text, so Disconnect is gone until the dialog is opened again. Disconnect itself works on such a server.
- At 390 px a refused create still shows its error below the fold of the form.
