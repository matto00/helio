## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD `ce8cb21186d6933518b994e3f70d37f828d93227` against the live base `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f` (`resolve-review-base.sh`, main, origin; still origin/main after a fetch). I read the production diff before the earlier reports.

The change is sound and the round-2 defect is fixed. **CI is red at this HEAD** (three jobs). I traced all three and none points at this diff, but they must be rerun and pass before the merge.

### What I verified (with evidence)

**CI failures at this HEAD (run 50759073670, attempt 1)**

| Job | Cause in the log | Check |
| --- | --- | --- |
| `backend (1)` | 840 s `ci-sbt` deadline. No failed test. `CreateSourceEnvelopeSpec` aborts 5 s after the deadline fired, when its Postgres connection dropped during migration. | That spec passes locally: 6 of 6 |
| `backend (3)` | 840 s `ci-sbt` deadline. No failed or aborted test. | Log read only |
| `e2e (4)` | `hel1566-chart-entrance.spec.ts:15`, 240 s test timeout; 110 others passed. This diff touches no chart code. | Passes locally in 1.1 min |

Test compilation took 198 s of the 840 s on `backend (1)`. Five e2e jobs were still pending at my last look.

**Key and token secrecy**, on the running app with a throwaway RSA key made at run time
- Probed: create, infer, test, list, refresh, preview, sample, rename, config edit, pipeline create and run, and reads by another user (404). No response held the key, its `private_key_id` or `PRIVATE KEY`.
- A truncated body, a key sent as a JSON object, and a damaged PEM each gave a 400 that quotes no input.
- The backend log had 0 matches for the key material. Token failures log only the exception class.
- After a real save from the form, the key was not in the DOM, any input, or browser storage.
- By reading: every BigQuery request carries the token-redaction attribute, and the returned error text is scrubbed again. MCP errors carry rule text only.

**Token endpoint:** a foreign `token_uri`, and Google's own with one extra slash, are refused with a 400 on create, infer and test. Nothing was stored. `scopedCredentials` pins the endpoint and the single read-only scope.

**Read-only and 1 GiB guards:** DML behind a comment gives a 400 on all three routes. The dry run must report `SELECT` and a parseable estimate of at most 1 GiB; both fail closed. The real query carries `maximumBytesBilled: "1073741824"`. The driver spec covers each case.

**Atomic writes and delete paths**, on the lane database
- Refused creates left 0 credential rows.
- Deleting one of two sources removed only its own key. Deleting the user left no orphaned `bigquery:` row.
- The failed-insert and teardown specs pass.

**Beside Google Sheets:** one user held a Sheets connector and BigQuery sources together. Deleting a BigQuery source left the Sheets connector's credential in place. My Sheets *source* request was refused for my own missing `spreadsheetId`, so I did not create one in the app; the Sheets specs pass.

**Constraints:** C101 and C103 to C106 hold by code and specs. C102 holds by the committed classpath lists, which I diffed: identical, 255 entries each. V167 is still free on origin/main.

**Acceptance criteria:** each traces to code and a passing spec. No live BigQuery read exists anywhere; the PR says so.

**Gates I ran**
- Backend `testOnly` (BigQuery, Sheets, connector, SQL guard, redaction, credential surface, teardown): 31 suites, 728 passed.
- Frontend jest (sources, connectors, toasts): 80 suites, 719 passed. helio-mcp: 2 suites, 12 passed.
- e2e hel527 and hel2181: 7 passed. Typecheck, eslint on changed files, and prettier on changed files: exit 0.

**UI**, screenshots in both themes at 1440 and 390 px
- The selected read mode is clear in all four. The e2e measured 1.179:1 light and 1.167:1 dark, the values DESIGN.md section 3 gives.
- Fields, labels, spacing and buttons match the rest of the modal, and nothing scrolls sideways. The plain icon sits well with the other tiles.
- The only console errors were the expected 400s.
- Evidence, under `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/sk3/`: `light-1440-table.png`, `dark-1440-query-error.png`, `light-390-query-error.png`, `dark-390-table.png`, `created.png`.

**Not checked by me:** the full backend, frontend and e2e suites, a production build, and any mutation. For mutations I relied on the committed red runs.

### Verdict: CONFIRM

### Non-blocking notes

- **Before merge:** rerun the three failed jobs. A repeat failure of `hel1566-chart-entrance`, or a real failed test in a backend leg, would need a new look. Add this HEAD's two deadline hits and the e2e timeout to the PR body's "CI rerun" section, which stops at earlier commits.
- **The source panel's Preview button does not read BigQuery.** `SourceDetailPanel.tsx:162` answers "Preview is not supported for BigQuery sources", as it does for SQL. The PR body lists preview as a run path; that is true of the API only, so it should say so.
- **Slow file then fast file:** the slow file's text wins. Low severity: key files are a few KB and the text box shows what will be sent. One comparison after the `await` fixes it.
- **Malformed row cell gives a failed Future:** low. Google would have to break its own format, and no key or token is involved.
- **Zero with a huge exponent becomes null for floats:** negligible; BigQuery does not send that form.
- **Same as the SQL form, not caused here:** action buttons wrap after a failed test; a source can be saved with a blank name; a create whose first read failed still shows only the success toast.
- The read-mode track spans the field with its two options at the left. Cosmetic.
