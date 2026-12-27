## Evaluation Report — EVAL_CYCLES=3 (evaluation-6.md)

Reviewed commit `efc6bfd03e7701117459cf283d7e7efe905bb498` (since the last review: `33f1d0a35..efc6bfd03`), live base `79437e2f694774dd58fabc9f86a21347cfadf957`.

### Phase 1: Spec Review — PASS

- Change request 1 of `evaluation-5.md` is fixed. Outbound replies are not quoted in the log: a failure line holds exception classes, and the connection test's line holds the status, a fixed word for the body's kind and the redacted excerpt.
- A rotation names both addresses of the secret. One that names neither value of a pair is a `400`, a stale expected address is a `409` decided on the locked row, and an access token that moves either origin gets a `403`.
  Nothing is written in any of these cases.
- The completion page names the token URL's origin, which is where the secret typed there goes, and the client ID.
- `design.md` D5 and D6, the API contract entry and `docs/secrets-inventory.md` match the code.

### Phase 2: Code Review — PASS

**The cached secret and concurrent writes.** Read: a fetch that began before a rotation or delete is not stored, because its entry is gone. One that begins afterwards cannot decrypt the old credential row. Probed over real sockets and
Postgres, 60 rounds with 2,856 reads, 300 rotations and 60 deletes, a fifth of the API answers a `401`: a read that began after the last rotation always used the newest secret, no entry was left for a deleted Connector, and no
new sign-in was started for one.

**The addresses on the server.** Every write that binds or keeps a secret was traced: create, completion, PATCH, rotation and the change to `none`. Each compares the locked row with what the request was checked against, or cannot move the address.

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build, schema drift, OpenSpec hygiene, Scala quality | exit 0 |
| `npm test` | root 1,431 passed; frontend 14,005 passed; 0 failed |
| Backend: this change's specs, every connector, completion, REST, connection test, sign-in, outbound client and logging spec (168 suites) | 1,821 passed, 0 failed |
| e2e `hel595`, `hel2274`, `hel1717` | 8 passed |

The executor's eight full shards were read, not repeated: every one exits 0 with 0 failures.

### Phase 3: UI Review — FAIL

Edit form, sign-in dialog and completion page checked in the running app at 1440 and 390 px, light and dark: no overflow, no page error, consistent in both themes. The console holds only the browser's line for the deliberate `409`.
One defect: change request 1.

### Overall: FAIL

### Change Requests

1. **Blocking. After a `409`, the sign-in dialog does not say that the token URL changed when the base URL changed too.** `ChangeSignInModal.readAgain` returns the base URL's message and stops (`ChangeSignInModal.tsx`).
   - Reproduced at both sizes and in both themes: the dialog is open with a secret typed, and another signed-in session of the owner re-keys the Connector with a new base URL and a new token URL. After the `409` the message is "This connector's address
     changed to https://moved.example.test/v1. Check it, then try again." The Token URL field has silently changed to the new address, and the typed secret is still there.
   - One more click on Save sends that secret for the new token URL. The token URL is the address the secret goes to, so it is the one that must be named. The field does show it, and the server is right to accept the request.
   - The same step also replaces a client ID, scope or method the person had typed, unless the token URL was edited as well. The comment above it says "What was typed stays". A secret can so be saved with another client ID than the one typed.
   - Required: name every address that changed, the token URL first. Keep each sign-in field that was edited, and replace only the untouched ones. Add a Jest case with both addresses changed and a typed client ID.

### Non-blocking Suggestions

- At 390 px the message after a `409` stands at the end of a scrolling form and is mostly below the visible part. Scrolling it into view, or showing it above the fields, would help here.
- `OutboundRepliesNotQuotedSpec` reads what the appender writes, which is the right level. No case covers a failure whose causes are nested deeper than the five classes the line names; nothing else is lost by that.

### Critical Path

Change request 1 is the only thing that blocks: one function in one frontend file and one Jest case. The server's rules, the token cache, the logging and the other screens pass. Recommendation: one narrow round for it, then an evaluation of that diff and
the connector Jest files only.
