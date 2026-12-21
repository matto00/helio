## Evaluation Report — Cycle 6 (evaluation-6.md)

Reviewed HEAD `ce8cb21186d6933518b994e3f70d37f828d93227` (delta `1688a8cc6..ce8cb2118`, base `a7ba9e3e5`, still origin/main).

### Phase 1: Spec Review — PASS

Issues: none.

- The delta holds only the stated scope: `BigQueryForm.css`, `BigQueryForm.tsx`, their jest and e2e tests, four evidence files, and evaluation-5.md and skeptic-final-2.md, both byte-identical to their persisted copies.

### Phase 2: Code Review — PASS

Issues: none blocking.

- **CSS:** the override is the one DESIGN.md section 3 calls for and matches `DashboardAppearanceEditor.css:163`. It is scoped to this form.
- **Key reset:** `clearKey()` is the only place the form drops the key, and it runs in the `finally` of every save.
- **Mutations** (throwaway worktree, since removed; the delivery tree was not touched):
  - With the CSS rule and the input reset removed from the served files, 3 of the 5 hel527 e2e tests fail: 1.00:1 light, 1.04:1 dark, and the failed-save test.
  - With the reset line removed, the new jest test fails (1 failed, 6 passed).
  - Both match `red-cycle5-e2e.txt` and `red-cycle5-jest.txt`.

**Gates run at this HEAD**

- jest, `features/sources` and `features/connectors`: 78 suites, 685 passed.
- e2e hel527, hel2181, hel2029 editor indicator, hel2034 desktop and phone: 15 passed.
- typecheck, frontend build, format:check, eslint on the three changed TS files: exit 0.
- check:tokens, repo-integrity, e2e-types, openspec, e2e-user-cleanup, e2e-evidence-paths, no-credential-leak: exit 0.

**Not re-run:** the rest of jest and e2e, all backend suites, helio-mcp, and root lint (known CON-313 failure). No backend or helio-mcp file changed since evaluation-5. CI at last look: 11 pass, 19 pending, 0 failed, so CI must finish before merge.

### Phase 3: UI Review — PASS

Running app at this HEAD, new screenshots. Create and infer were stubbed for the save flows, because no real Google project is available.

**The control**

- Selected option against the modal: 1.179:1 light and 1.167:1 dark at 1440, 1100, 768 and 390 px, for both options. The appearance editor measures the same two values at 1440.
- By eye, the selection is clear in both themes at 1440 and 390 px and looks the same as the editor's. No page scrolls sideways.
- Next to the SQL form, fields, labels and gaps match. SQL's Dialect picker uses accent chips, a different existing control.
- The editor has no visible button at 390 px, so there was nothing to compare there.

**Key text and file input**

| Step | Text box | File input |
| --- | --- | --- |
| Choose A, then B | B | b.json |
| Save refused (400), key sent was B | empty | empty |
| Choose B again | B | b.json |
| Save fails on the network | empty | empty |
| Save succeeds, form reopened | empty | empty |
| Choose A, then edit the text | edited text | a.json |
| File selection then emptied | edited text | empty |
| Slow file, then a fast one | the slow file's text | the fast file's name |

- The failed save shows its error, and the form keeps the other fields.
- Console: one 401 from `/api/auth/me` on the login page before sign-in; no other error.

Limit: Playwright fires `change` itself, so no test proves that a real file chooser fires again for the same file. The input is empty after the save, which is the condition a browser needs.

Screenshots, under `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/eval/c6-shots/`: `bq-{light,dark}-{1440,390}-table.png`, `editor-{light,dark}-1440.png`, `sql-{light,dark}-{1440,390}.png`, `after-failed-save.png`.

### Overall: PASS

### Non-blocking Suggestions

- **Two files chosen in quick succession can load the wrong one.** `handleKeyFile` (`BigQueryForm.tsx:61-64`) does not check that its file is still the chosen one when the read ends. I had to delay the first read by 1 s to show it. Key files are a few KB, and the text box shows what will be sent. This PR introduced it; the fix is one comparison after the `await`.
- After the text is edited by hand, the input still shows the earlier file name. The text box is what gets sent.
- The control's track still spans the field with its options at the left (skeptic-final-2 note, a visual judgment).
