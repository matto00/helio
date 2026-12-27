## Evaluation Report — EVAL_CYCLES=4 (evaluation-8.md)

Reviewed commit `4db33d047c59c104228601e2b8c9475f4a4c3216` (since the last review: `5fd40cce4..4db33d047`), live base `3e0b4692131e9624c038ee9f9f299818d8b43a07`.

### Phase 1: Spec Review — PASS

The change request of `skeptic-final-3.md` is met. The lookup returns the token URL's origin as `destination` and the base URL's as `apiDestination`. The page says which address gets the client secret and which gets the access token, before
the submit and tied to the field. The delta for `pending-connector-handoff`, `design.md` D5 and D7, the response schema, the shared fixture and the API contract entry say the same.

**The addresses shown are the ones used.** Both come from the stored row. A pending Connector's origins, sign-in settings and auth type cannot be changed, which is decided on the locked row; to change them it has to be deleted, and its link with it.
A route case follows one Connector through lookup, refused edits, submit and first read: the secret reaches the first address shown and the access token the second.

**Where a person enters a secret for this type.** The search went from the component that holds the field and from every call that creates, rotates or completes a Connector. It found the create form (also opened from a source form), the inline setup on two
review pages, the sign-in dialog and the completion page, and no other. Each shows both addresses in full or names both origins.

### Phase 2: Code Review — PASS

- **Odd addresses.** 26 base and token URLs with user-info, encoded separators, control and look-alike characters, odd ports and missing hosts were tried. Each one that the validator accepts prints the origin a request would use.
  Encoded separators in the host are refused when the Connector is prepared. User-info in the base URL is refused on create, pending create, rotation and PATCH.
- **Reading stored settings with `StoredJson.parse`.** 40,000 generated configs, some cut short, and six degenerate ones give the same result as the plain parse.
- The code is small and in the right places: one tuple field, one response field, one condition on the page.

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build, schema drift, OpenSpec hygiene, Scala quality | exit 0 |
| `npm test` | root 1,431 passed; frontend 14,013 passed; 0 failed |
| Backend: this change's specs, every connector, completion, REST, connection test, sign-in and stored-JSON spec (156 suites) | 1,725 passed, 0 failed |
| e2e `hel595`, `hel2274` | 5 passed |

### Phase 3: UI Review — PASS

The completion page was opened without a session at 1440 and 390 px, light and dark:

| Case | Seen in all four runs |
| --- | --- |
| Two origins | "Helio will send this client secret to https://login.example.test for the client ID billing-reader. The access token it gets there goes to https://api-1.example.test." above the field, and the field refers to it |
| Equal origins, with a port | Both sentences, the same origin twice |
| Long host names | They wrap; no overflow |
| Either address missing from the lookup | "This completion link cannot be used. Ask for a new one.", no field and no button |
| Submit from the keyboard | "Client secret submitted. The Connector is now ready to use — you can close this page." |

No page error; the console holds only the browser's line for the check of a session that is not there.

### Overall: PASS

### Non-blocking Suggestions

- The page's first sentence still says "A credential is needed to finish setting up this Connector." With the label and button saying "client secret", that sentence could too.
