## Evaluation Report — Cycle 7 (evaluation-7.md)

Reviewed `9157578da69b6b1911827e236dc5a41333d7ffd5` against base `c4752535723f43631d372a0e052f1965a4f422f5`, resolved live. The focus was the diff
`d3c054b15..9157578da`, which answers the two change requests of evaluation-6. Both are fixed, and I found no new defect.

### Phase 1: Spec Review — PASS

Issues: none. The diff touches only the Sheets form, the shared picker's Retry code, their tests and evidence. No file under `backend`, `schemas`,
`helio-mcp`, `shared-test-fixtures` or `.github` changed since cycle 3.

### Phase 2: Code Review — PASS

Issues: none.

- The connector message is now computed from the connector, the list status and whether a submit found none, so it cannot outlive its cause.
- The refocus check runs after Retry is gone and acts only if focus is on `<body>` or nowhere, as `GoogleSheetsGrantPanel` does.
- The REST form does not opt in to Retry, so none of this runs there. Its guard test passes.
- The commit was made with `-n` and says so, with the reason.

| Gate | Result |
| --- | --- |
| ESLint on the changed files, `format:check`, frontend `typecheck` | Pass |
| Frontend jest: sources, connectors, the Google return | Pass: 95 suites, 880 tests |
| `e2e/hel514-*`, `e2e/hel2181-*`, `e2e/hel527-*` | Pass: 22 of 22 |

### Phase 3: UI Review — PASS

I reran my cycle 6 scripts unchanged, because they had caught both defects, and added the empty list and a connector created from the picker. Port 5946,
my own Chromium, both themes, 1440x900 and 390x844. The grant and the list's failures were set at the network level; creates were real. Every row held
in all four combinations.

| Case | Result |
| --- | --- |
| Failed list, before Create | Only the banner with Retry |
| Failed list, after Create | "Use Retry…" if a connector was restored, "A Connector is required." if not |
| Retry then resolves the connector | No message left, focus on the picker, Enter creates one source |
| User picks a connector, or creates one from the picker | "A Connector is required." goes |
| Retry finds an empty list | Focus on "+ Create new Connector", and "A Connector is required." is shown, which is true |
| Retry fails again, user stayed on it | Focus back on Retry |
| Retry fails again, user moved to Range | Focus stays in Range |
| Retry succeeds while the user types in Tab | Focus stays, and Tab holds the full "Sheet9" |
| Connect while the list loads, failed, or lacks the connector | As in cycle 6: kept, kept, and not selected |
| REST form on a failed list | Same as main: the empty state, no Retry |

The executor's walk (`walk-c8b.txt`) agrees with these results wherever the two overlap.

Evidence, all under `/home/matt/Development/helio/.concertino/runs/HEL-514/evidence/.concertino/scratch/HEL-514/eval7/`: `retry.txt`, `redo.txt`, `extra.txt`,
`e2e.txt`. For Connect after a failed or emptied list use `redo.txt`; `retry.txt` presses before the list settles.

### Overall: PASS

### Non-blocking Suggestions

- While a Retry runs, focus is on `<body>`, because the shared `InlineError` disables its button. It comes back when the fetch ends. This is shared
  behaviour and outside this ticket, as the executor reports.
- On a fresh form with a failed list, Create says "A Connector is required." The banner explains why, so this is only wording.
