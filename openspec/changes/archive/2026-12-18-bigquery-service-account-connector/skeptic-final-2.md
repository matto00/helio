## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `1688a8cc6f625efe7bb4b860a44e7b696044531f` against the live base `a7ba9e3e5c4b786e6d56dd9499bad7db9edaab4f` (`resolve-review-base.sh`, main, origin). I formed this view before reading evaluation-5.md and did not rely on skeptic-final-1.md.

The backend, the secrecy work and the Sheets merge hold up. One UI defect blocks: in light theme the form's read-mode control shows no selection. The fix is one CSS rule.

### What I verified (with evidence)

**Secrecy, on the running app** (5959/8866, lane DB, a throwaway RSA key generated at run time; output from `.concertino/scratch/HEL-527/sk2/probe.py` and `probe2.py`)
- No response contained the key, its `private_key_id` or `PRIVATE KEY`. Routes probed: create, infer, test, list, refresh, preview, sample, rename, config edit, pipeline create and run, workspace context, connector types and brands.
- A key sent as a JSON object instead of a string gives a 400 that names only the field.
- The backend log had 0 matches for the key material. Token failures log the exception class only.
- Google's real token endpoint refused the fake key. Create answered 201 with a `fetchError`; refresh, preview and sample answered 502; test answered 200 with `ok: false`. None was a 500.
- By reading: every BigQuery request carries the redaction attribute, and `scrub` runs again on the returned error text. The parse-failure log line in `RestRequestIssuer` is the known HEL-2203.

**Token endpoint:** a foreign `token_uri` or `universe_domain` gives a 400 before anything is stored. `scopedCredentials` builds from the validated fields, pins the URI and sets the one read-only scope.

**Read-only and billing guards**
- DELETE, a two-statement DROP, EXPORT, CALL, BEGIN, MERGE, LOAD and GRANT were all refused with a 400 on the running app.
- `ASSERT true` passes the first layer, as designed. Only the dry run's `statementType` check stops it; the driver spec shows that check refusing `SCRIPT`, `INSERT` and an absent type.
- The estimate check fails closed, and the real query carries `maximumBytesBilled: "1073741824"` (code read, driver spec passes).

**Atomic writes and delete paths**
- `insertWithCredential` is one transaction; the spec for a failed source insert leaves no credential row.
- On the lane DB: a refused delete (409) kept the key; a real delete removed exactly that key; deleting the user removed the remaining key and source.
- `git grep` over `backend/src/main` finds only the source delete, the tagged teardown and the one-off V119 clean-up as statements that delete `data_sources` rows. The first two remove the key.

**Merge with Google Sheets**
- Ten files are touched by both HEL-504 and this branch. I read the diff from main for the eight main-side files; it only adds to HEL-504's text and code, apart from the README and skill lines that had to change.
- The Sheets specs and the BigQuery specs pass together (below). I did not create a Sheets connector through the running app.

**Acceptance criteria:** all traced to code and a passing spec: typed schema with nullability, DDL/DML refusal, read-only scope, no key in responses, auth failure as an envelope, mocked client through the override hooks, `parseKind` round trip, paging with truncation.

**Gates I ran**
- Backend `testOnly` on the BigQuery, SQL guard, connector, Google Sheets, credential-surface and workspace teardown specs: 31 suites, 738 passed, 0 failed.
- Frontend jest for `features/sources` and `features/connectors`: 78 suites, 684 passed. Typecheck: exit 0.
- PR CI at last look: 22 pass, 8 pending, 1 skipped, 0 failed.

**Not checked by me:** full backend and frontend suites, helio-mcp jest, e2e, lint, the classpath diff, mutations (evaluations 1 to 5 report them), and any successful live BigQuery read.

### Verdict: REFUTE

### Change Requests

1. **The "Read" control shows no selected option in light theme (`frontend/src/features/sources/ui/forms/BigQueryForm.css`, control at `BigQueryForm.tsx:135`).**
   - `SegmentedRadioGroup` paints its selected option with `--app-surface-raised`. The Add source modal is an `--app-surface-strong` surface, and in light theme both are `#ffffff`.
   - Measured on the running form, selected background against the modal: **1.00:1 in light, 1.04:1 in dark**. In light, only the text shade marks the selection (2.6:1 between the two labels).
   - DESIGN.md section 3 (HEL-866, marked mechanical) requires `--app-surface-soft` for a state inside a modal. `DashboardAppearanceEditor.css:161-165` already carries this exact override for the same component, with a comment giving the same two ratios, and `e2e/hel2029-backgrounds-editor-indicator.spec.ts` covers that indicator. This form has no override.
   - How it was missed: evaluation-1 asked for the shared control, and evaluation-2 then reused the cycle-1 screenshots, taken before the control changed.
   - Fix: add `.bigquery-form .ui-segmented__indicator { background: var(--app-surface-soft); }`. I injected this rule in the running page and measured **1.179:1 light and 1.167:1 dark**, the values DESIGN.md lists.
   - Add a rendered check that fails today, for example in `e2e/hel527-bigquery-source.spec.ts`, comparing the indicator with the modal background in both themes the way the hel2029 spec does. jest cannot see this.
   - Evidence:
     - `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/sk2/modal-light-segmented.png`
     - `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/sk2/seg-light.png`
     - `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/sk2/form-1.png` (dark)

### Non-blocking notes

- **PR body, please update before merge (no commit needed).**
  - It is honest about the missing live read (HEL-2200), the `statementType` risk and the scope choice.
  - It does not mention HEL-2203: a 200 reply that is not JSON is logged with its text, so an echoed access token could reach the log.
  - Its backend counts belong to `e493260a7`, before the squash, the Sheets merge and the last two fix rounds. Give the counts for this HEAD.
- **The key is cleared after a failed save, but the file input still shows the file name.** From reading the code: the form then looks filled while the key is empty, and choosing the same file again may not fire a change event. Resetting the input with the state would fix it.
- **The segmented track stretches across the field while its two options sit at the left.** `DashboardAppearanceEditor.css` makes the options share the width. Worth doing with change request 1.
- **Shared with the SQL form, not caused here:**
  - After a failed connection test, "Infer schema" and "Create source" shrink and their labels wrap past the 32 px button. Both forms measure the same.
  - A 400 from the test route shows "The connection test could not run. Try again." instead of the server's reason, so a malformed key gets unhelpful advice.
- `helio-mcp/README.md` lists `create_sql_data_source` but not `create_bigquery_data_source`. That table already omits many tools.
- An estimate just over the cap reads "would process 1.0 GiB, over the 1 GiB limit".
- If a finished result has a `pageToken` but no job reference, `BigQueryReader.results` returns the first page as complete. BigQuery is not known to answer that way.
- The two carried notes stand: a malformed row cell gives a failed Future, and a zero with a huge exponent becomes null for float types.
