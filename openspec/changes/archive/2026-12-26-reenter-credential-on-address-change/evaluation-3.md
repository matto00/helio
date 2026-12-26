## Evaluation Report — EVAL_CYCLES=2 (evaluation-3.md)

Reviewed at `ee264cd787f90d1d84df218728983f151a0b1108` against base `ca0b53247`. Since the last report only three shared stylesheets, one e2e
spec and the change directory differ.

### Change request of evaluation-2.md
Done: a long address wraps in the edit form's hint, in the server message and in the "Replace credential" description, at 1280 and 390 px
in both themes. The e2e spec now measures the dialog's body, and its committed red run fails in all four cases without the styles.

### Phase 1: Spec Review — PASS
Issues: none. The added text is neutral. The findings of evaluation-2.md on the lookup, refusals and spec deltas still apply: nothing they
rest on changed.

### Phase 2: Code Review — PASS
| Gate | Result |
| --- | --- |
| lint, `format:check`, typecheck, frontend build, every `check:*` of the pre-commit hook | all exit 0 |
| `npm test` | 1427 root and 13886 frontend tests passed |
| `e2e/hel2274-connector-address.spec.ts` | 4 passed |
| Backend | not run again: no backend file changed. The results of evaluation-2.md, at `1c49118b0`, apply |

Issues: none.

### Phase 3: UI Review — FAIL
`overflow-wrap: anywhere` also lowers the smallest width a text can take. I went through the places that use these four styles, picked the
ones where the text shares a row or a table column with other content, and compared them in the running app with and without the rule.

- **"Analyze with AI" step, output field row: worse than before.** The message sits in a flex row beside the name field, the type and three
  buttons. It now shrinks below its longest word and breaks inside words:

  | Width | Message | Without the rule | With the rule |
  | --- | --- | --- | --- |
  | 390 px | "Output field name is required" | 48 px, 4 lines, whole words | 25 px, 8 lines: "Out/put", "nam/e", "req/uire/d" |
  | 390 px | "... is declared more than once" | 50 px, 6 lines, whole words | 25 to 28 px, up to 12 lines |
  | 390 px | "... collides with the input field" | 43 px, 6 lines, whole words | 27 px, 9 lines |
  | 1280 px | "Output field name is required" | whole words | "require/d" |
  | 1280 px | "... is declared more than once" | whole words | "declare/d" |

  At 768 px nothing changes. Pictures: `.concertino/runs/HEL-2274/evidence/eval3/ai-empty-390-after.png` and `-before.png`; numbers: `wrap.txt`.
- **Settings, API tokens table, error under Revoke**: the column narrows below the longest word ("Service temporarily unavailable" takes 5
  lines at 61 px, and 3 lines at 65 px with the fix below). "Internal server error" is unchanged. The agent memory table has the same
  cell styles; I did not measure it.
- The other places I read (dialogs, stacked forms, banners, full-width table rows, wrapping rows) give the text its own line, so the rule only acts
  when a word is wider than the container.

### Overall: FAIL

### Change Requests
1. Use `overflow-wrap: break-word` instead of `anywhere` in the four rules: `frontend/src/shared/ui/FormField.css` (`.ui-form-field__error`,
   `.ui-form-field__hint`), `frontend/src/shared/ui/Modal.css` (`.ui-modal__description`) and `frontend/src/shared/chrome/InlineError.css`
   (`.inline-error`). It still breaks a word wider than its container, but does not lower the smallest width, so rows and columns keep the
   size they had. I tried it in the running app with a long host: hint, server message and description all wrap with 0 px sideways
   scroll at 1280 and 390 px, exactly as with `anywhere` (`evidence/eval3/alt.txt`). No other change is needed; the e2e spec stays as it is.
   `ConnectorCompletionPage.css` can keep `anywhere`: that line has its own block.

### Non-blocking Suggestions
- A guard for it: a short e2e or CSS test that the "Analyze with AI" message at 390 px breaks only between words (`midWordBreaks` in the
  e2e spec already does this).

### Critical Path
This is the last evaluation the budget allows. One thing stands between the branch and a pass: the four-word change in request 1, in three
stylesheets, no behaviour change. It is measured to work. Everything else in the change has passed. Recommendation: allow one narrow extra
round for it, checked by the e2e spec of this change and one look at the "Analyze with AI" row at 390 px.
