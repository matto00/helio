## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `24b4b6cc5bb7083c557b38ab4b93b4f32128539a` against base `37eb84ab50e8be93d94681fea15e845e9ad264a0` (resolved live).

### Phase 1: Spec Review — PASS

Issues: none.

- **Busy Google**: `429` and `500` to `599` end in fixed texts on every surface, the stored run error included (`RestSignIn.sheetsText`,
  `GoogleSheetsReadMessageSpec`, `GoogleSheetsRefusalSpec`).
- **Disconnect**: Helio's copy goes first, then Google is asked; an unconfirmed end is said in both places.
- **Refused reads**: one conditional `UPDATE` on the database clock, claimed before Google is asked, so it holds on several instances.
- The 10-minute window is in `.claude/skills/helio-api-contract/SKILL.md` and `GOOGLE-SHEETS.md`. No migration. The schema for the new
  `200` body is in the same change and is checked from both sides. `openspec validate --strict`: valid.
- Open on purpose, by the driver's order: task 3.6 (merge main, then one full backend suite) and the owner's yes for `removed-tests.json`.
  This PASS does not cover either.

### Phase 2: Code Review — PASS

Issues: none.

**Gates** (logs read in `/home/matt/Development/helio/.concertino/runs/HEL-2331/gate-logs/`; each names this commit and exit status 0):
`lint-1798708171597-2221089.log`, `format-1798708194630-2223906.log`, `test-1798708390101-2236065.log` (1471 suites, 14695 tests),
`build-1798708392224-2236459.log`. The full backend suite was not run, as ordered.

**Run by me**: 12 backend suites, 135 tests, 0 failed (the changed Google Sheets specs and `FeatureFlagWiringSpec`), log
`/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/eval1-sheets-specs.log`; plus
`check:test-rules`, `check:schemas`, `check:openspec`, `check:scala-quality`, `typecheck`, all clean. No changed test or source file passes 400 lines.

Points looked at for themselves:

- **The 5 seconds**: a timer completes the answer whatever the request does (`GoogleTokenClient.revokeImpl`). A reply after the deadline is
  read with 1 ms left and so cancelled; an endless one is cut by the same deadline and 4096 bytes; the pool is its own, with connect and
  idle limits of 5 s and no retry. The spec hangs 6 calls each way and then gets a normal answer. Mutation 11 (no deadline) is red.
- **Helio's copy first**: `removeIfRefreshCredential` before `revoke`; a spec looks at the empty tables while Google has not answered. A
  database failure answers `500` and asks Google nothing. Mutation 7 (revoke first) is red in 4 tests.
- **No test reaches Google**: every client in `backend/src/test` is the stub, which overrides `revokeImpl`, or has its token endpoint on
  `127.0.0.1`, from which the revoke address is derived. `FeatureFlagSheetsRoutesSpec`, the older spec that sends the `DELETE` with a stored
  grant, uses the stub. The one browser test that sends a real `DELETE` has no stored grant.
- **Nothing leaks**: the token travels in the form body only; a log line holds the status and a code of `[a-z_]` characters, or an exception
  class. The reply is never logged. `GoogleSheetsRedactionSpec` covers the new `200` body.
- **Red evidence**: raw runner output, committed with the red tests before the main code (`f7a464bc5`, `1e9b73692`): 10, 12 and 7 failures.
  All 12 mutation logs show the expected test failing, and the files mutated for the disconnect match their hashes again.
- **Owner's test rules**: no new browser test, no new spec file; existing specs were extended. The replaced test is listed with its survivor,
  and `mutation-check-kept.txt` shows that survivor red.

### Phase 3: UI Review — PASS

Issues: none.

Real app on the lane database, both themes, at 1280 and 390 px. All `google-sheets` routes, the flag and the tile were mocked in the browser and
every other host was aborted, so no request could reach Google.

- Settings: the sentence is there before and during the confirmation, with the flag on and off. After an unconfirmed disconnect the text
  follows "Google Sheets is disconnected." in the paragraph that has focus, also when the status read after it fails. A confirmed one adds nothing.
  A failed one keeps the row and the button.
- Add source: the sentence is under Disconnect; the unconfirmed text is under Connect, and focus goes to Connect. Disconnect is disabled while waiting.
- No sideways overflow in any state. The only console message is the web font that I aborted.

Evidence in `/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/eval1/`: `m-light-desk.png`,
`m-dark-desk.png`, `m-light-phone.png`, `m-dark-phone.png`, `m-confirm-desk.png`, `m-confirm-phone.png`, `ui2.txt`.

Not looked at in the app: 1100 and 768 px (the change is text in existing paragraphs), and the panel with Reconnect shown (Jest covers it).

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- In Add source, when the disconnect fails or the status read after it fails, focus falls to the page body. The focus code is not touched by this
  change. It matters slightly more now, because the unconfirmed text can appear in the second case; the panel is a live region, so it is still announced.
- That a busy text comes at once when Google asks for a longer wait than the retries allow is stated in three documents. It follows from the generic
  retry code; no Sheets spec shows it.
