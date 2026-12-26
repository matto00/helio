## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Re-evaluation after merging main. Reviewed commit `ea20b007a5a009581db0e9fec76e852f0e899c03` against base
`79437e2f694774dd58fabc9f86a21347cfadf957` (still the head of origin/main).

### Phase 1: Spec Review — PASS

Issues: none.

- The merge loses nothing. Replaying it with `git merge-tree` gives the committed tree except for four files: the one code line in
  `ConnectorAddressWrites.scala`, `changed-files.md`, `stores.md` and the saved guard failure. The branch's diff against main names the
  same files as before the merge plus `ConnectorAddressWrites.scala` and that saved run. No file under `frontend/` or `e2e/` differs
  from main.
- `stores.md` matches the app. A dataset holding `1e500` shows "Failed to load this dataset's rows." with Retry, and "Add row" is
  disabled. I did not repeat the later-page case (row 121).

### Phase 2: Code Review — PASS

Issues: none that block.

Gates: `testOnly` over 154 suites (Connectors, secret destination, storable values, stored JSON, data sources, datasets, form submit,
webhook, upsert, malformed bodies, existence): 1736 passed, 0 failed, 3 cancelled. `check:schemas`, `check:spec-structure`,
`check:openspec`, `check:scala-quality`, `check:repo-integrity` and `format:check` pass. I did not run the whole backend suite.

**Can a request keep a stored secret while moving a Connector? No.**

- From the code: `secretFree` true on a move makes `mayRetire` true, so a bound secret is always replaced with an empty credential in the
  same transaction. `secretFree` false on a move with a bound secret is always a refusal. No value of `secretFree` gives "moved and
  kept", so the parser cannot open that path.
- Live: 64 edits, crossing six stored configs, nine sent configs (raw or escaped U+FFFF in a value, a name and `authType`; `1e150`;
  `1e500`), a session or an access token, and move or no move. In none did the address change with the old credential still bound or
  still stored.
- `rotate` does not parse the config.

**Is a refusal skipped? Yes, in one narrow case, and safely.** A config that names `none` or `oauth2` and also holds U+FFFF or a number of
101 to 400 characters used to fail the parse, so the move was refused (`400`, or `403` for a token). It is now treated like any other
secret-free config: the move goes through and the secret is deleted. That is HEL-2274's own rule, and an ordinary `none` config does the
same for a session and a token today. A config that names a secret-using type is still refused, whatever else it holds.

**Unused import: yes.** `import spray.json._` in `ConnectorAddressWrites.scala` (line 8) is unused; the compiler confirms it with
`-Wunused:imports`. See the suggestions.

### Phase 3: UI Review — PASS

Servers on 7702/10609, a fresh `helio_hel2270` (dropped again), users deleted, servers stopped.

- The row grid shows the refusal at 1440, 1100, 768 and 390 px after HEL-2286, as an alert next to the field; the form does too. Nothing
  overflows, and the only console errors are the browser's lines for the `400`.
- A refused cell edit shows the text in the grid; the cell can then be fixed. A corrected form submits.
- The schema editor shows the `409` text for a stored U+FFFF row.

### Overall: PASS

### Non-blocking Suggestions

- Imports this branch leaves unused, compared with the same compile on main. The build does not check this and main already has many, so
  it does not block: `HttpRequest` in the new `api/http/DatasetBody.scala:3` (missed in evaluation-1), and `spray.json._` in
  `ConnectorAddressWrites.scala:8`, `AlertRuleRepository.scala:6`, `AuditEventRepository.scala:7`, `PanelGroupDbio.scala:8`,
  `OutputInsightRepository.scala:8` and `DataSourceReferenceRepository.scala:9`. `DataSourceAppendOps.scala` also has one more than on main.
- Follow-up (BUG, small, already on main): `ConnectorMeta.fromDomain` parses the stored config with a plain `parseJson`, so a `PATCH` whose
  config holds U+FFFF or a long number is saved and then answers `500`. The Connector reads use the same function, so they should fail
  too (not measured). Only the owner's own API call can cause it. After this merge the narrow case above also ends that way: the move
  and the deletion of the secret are saved, and the answer is `500` instead of the old refusal. One line (`StoredJson.parse`) fixes the
  answer; `stores.md` does not list Connector configs.
