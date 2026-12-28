## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `cef24f6386658f53235610a35340fb1d5935e008`, base `6c2a8d73f3579ed4ac456217ebba6676525a877a` (resolved live, still `origin/main`).
It covers the three tickets of the pull request together: HEL-542, HEL-2288 and HEL-2298.
No source read left Helio. Seeded sources had no stored key, bad creates are refused before a send, and loaded samples were mocked in the browser.

### Does this change permissions, the agent guard or how the owner's answers are recorded?

**No, none of the three.**
- Permissions: the migration touches only the `source_type` list. No role, grant or policy changes. Who may sample a source is as before. A preview of
  a billed node is now refused for everybody with access, owner included; that is the owner's HEL-2288 ruling, not a new role rule.
- Agent guard and answer recording: no file of either is in the diff. The git commit hook does change (HEL-2298). That is the project's own check
  runner, not the agent guard.

### What I verified (with evidence)

**Gate records.** All 66 records' logs match their stored hashes. I read the result lines of the full suites, the browser run and the main
self-tests, not every log in full. One record is a failure (the browser specs on `05af2a61a`); they pass on both later commits they ran on.

| Check | Result |
| --- | --- |
| Full backend suite, 7 shards, on `36fbe3a05` | 16,617 passed, 0 failed, 0 aborted; 26 cancelled, by their titles measurements and timing checks (I did not check each one's switch) |
| Full frontend jest, same commit | 14,194 passed, 1,424 suites |
| Five browser specs, same commit | 13 passed; new time about 34 s (HEL-2288) and 14 s (HEL-542), under the 45 s limit |
| Snowflake specs (`2a347a3fe`), billed page tests, types, lint, format (`cef24f638`) | exit 0 |

Since the full run, only two code comments, docs, a spec text, tests and a test helper changed (read as a diff), so it still stands.
My own re-run: `check:precommit-ci-parity`, exit 0, 36 of 36 hook checks covered by CI.

**A read nobody asked for.** Not found.
- From the code, I listed the server callers that load a source: runs, step preview, Output preview, backfill, sample, and the source's own
  preview, refresh, infer and create. Previews and backfill refuse before the engine starts. The rest needs a button, a schedule or a hook.
- Running app, both kinds, as root and as joined source: step, Output and all-Outputs previews and a sample without `load=true` answered
  `409 SOURCE_READ_BILLED` for owner and editor. A viewer got 409 on previews and 404 on the sample. A stranger got 404 everywhere. The free step
  before a billed join still answered 200.
- Writing a dataset row to a pipeline joined to either kind started no run within 14 s, and the answer says why.
- Backfill after a succeeded run I did not try in the app. I read its code, and `BilledSourceEditorReadsSpec` covers it in the full suite.
- Opening the pages as owner, editor and viewer, in both themes at 1280 and 390 px, sent no request for a billed source. The only automatic ones
  were for the free source beside it.

**One press, one read.** I clicked every offer on the page twice in the same instant: one request. Editing, discarding, leaving and returning
added none. One refresh sent one.

**An old sample shown as current.** No. Without a draft the header says "sample", the card shows the age, and a failed refresh says "Refresh
failed; showing the last sample." A billed source's query cannot be edited.

**A query that writes, a wrong host, a leak.** Not found.
- 18 bad creates (hosts in six forms, and DELETE, stacked, CALL, `->>`, COPY, MERGE, `SYSTEM$`, EXECUTE IMMEDIATE, GRANT, a closing-parenthesis
  trick, bad keys) gave 400 on create, infer and test. None echoed the planted markers, and no source or credential was stored.
- The flag off gives 403. A search of the server log for key and token patterns found nothing.
- I read the guard, lexer, account, request, reader and cancel code again. Round 1's points on the missing content type, the pasted host name, the
  cost note and the fingerprint text are fixed.

**A statement left running, memory.** By reading: one cancel, a server-side timeout on every statement, 192 MB held, 256 MiB received, rows charged
to the shared pool before they are kept.

**Cost statements.** Form, `docs/snowflake-sources.md`, spec, API reference and MCP texts agree with what the code and app do now. The arithmetic
(0.4 and 4.4 credits a day) is right. The launch condition is stated and both flags stay off.

**Merges.** I rebuilt four merges automatically and compared them with the committed ones. The HEL-2298 merge equals the automatic result. The
others differ where there was a conflict, where Snowflake and Twitch had to answer `billedPerRead`, and in one small move (the source page's
location line into its own file). Main's "never saved" logic for the live Output is kept, and I found nothing from main missing.

**HEL-2298.**
- The 16 removed classes are exactly the 16 approved. Moved checks are red under a deliberate fault (`red-d6.txt`: 5, then 1). `timings.md` names a
  red run for each shortened spec. I read part of the raw red log and the diffs of the memory, webhook and connection-limit specs, not all of them.
- The credential self-test drops only repeated baseline scans; the credential guard is untouched.
- Commit hook: with a temporary index I staged nine shapes (code beside a report, a deleted code file, a script inside `openspec/changes/`, look-alike
  folders, the hook itself, a main spec, nothing). Only the pure report commit skipped. The stated amend gap is documented and CI covers it.
- CI: the hang self-test now sits in the job that also runs on a reused main run. It skips only for a pull request whose files were read and
  do not touch it. This pull request changes `ci.yml` and `package.json`, so it runs here.

**Migration V175.** Its list is V171's plus `snowflake`. V171 is still the newest on main that sets the constraint, and V172 to V174 do not touch it.

**UI.** I looked at a selection of my screenshots: the form and the "sample not loaded" states in both themes and at both widths, though not every
combination of role, theme and width. The card, table and live Output share one quiet secondary button, the text wraps, and no pipeline page scrolls
sideways. A viewer is told who can load a sample and gets no button. The console showed only 404 and 502 resource lines; the 502 was my mock, and
I did not trace the 404.

Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-542/evidence/.concertino/` holds `skeptic-final-2-api.txt`, `skeptic-final-2-ui.txt`,
`skeptic-owner-root-light-1280.png`, `skeptic-owner-join-dark-1280.png`, `skeptic-viewer-root-dark-1280.png`, `skeptic-form-light-390-end.png` and
`skeptic-refresh-failed.png`. The API probe stopped at its last lines on a wrong column name of mine; I ran the stored-credential count by hand
(0 credentials, 0 sources). The verdict does not rest on file times.

### Verdict: CONFIRM

All three tickets may stay in the batch. Before the merge: archive the two open changes, and check again that V175 is free.

### Non-blocking notes

1. At 390 px, on the join's Preview tab, the floating "Dry run" button covers part of the "Read a sample" button at the initial scroll position. A
   slip there starts a dry run, which also reads the source.
2. A billed root shows "Read a sample of ..." in three places at 1280 px. It follows the design and one press fills all three, but it is a lot of
   the same button on one screen.
3. The MCP tools `preview_outputs` and `list_source_objects` name only BigQuery as an example of a billed kind. The flag they point to covers
   Snowflake too.
4. The backend weights files keep rows for the removed test classes. The lane's notes say the build ignores them.
