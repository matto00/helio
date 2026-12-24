## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 1ea65fab42b8e0aae7481190ebddbdbaa55239dd plus the uncommitted edits to design.md, spec.md and tasks.md.
The staged implementation follows an older D2 and is not judged here. No secrets file was read and no database was touched.

### What I verified (with evidence)

- What changed: `git diff -- openspec` shows D2, the "Only the local dev server is a target" requirement, tasks 3.6, 3.11
  and 3.12, and five boxes unticked (2.1, 2.7, 3.6, 3.11, 3.12). Nothing else. The orchestrator's claim is right.
- D2 against the backend's driver. I ran `org.postgresql.Driver.parseURL` (pgjdbc 42.7.13, the version in
  `backend/build.sbt`) on 16 synthetic query strings, with `dbu`/`dbp` as the `DB_USER`/`DB_PASSWORD` properties:
  - Precedence: `?user=u1` gave `u1` with `dbp`; `?password=p%40+x%26` gave `dbu` with `p@ x&`; both present, both from the
    URL. So "the URL wins, each on its own" is what the driver does, and so is "`+` as a space".
  - No redirect: `user`, `password` and `sslmode`, in two orders, left host, port and database alone. A password holding
    `?`, `/`, `@`, `:`, `=` or `;` did too, so the wide password grammar cannot smuggle a host. Positive control:
    `?password=a&host=evil` and `&PGHOST=evil` did move the host. D2 splits on `&` and refuses both.
  - Malformed encoding (`%zz`) is rejected by the driver as well as by D2.
  - Names are case-sensitive in the driver (`?User=x` had no effect), and `?user` with no `=` blanks the user. D2 refuses
    both.
- `backend/src/main/resources/application.conf` passes `DB_USER`/`DB_PASSWORD` as separate properties, with an empty
  default. "Empty counts as none" fits that.
- False `absent`: none opened. The connection is still built from fixed loopback values on 5432, and D3 still runs in every
  session. The accepted parameters only choose a login, and a wrong one is an error.
- Leak: spec and D2 now agree. The only output from the setting is a word of the script's own fixed list. The remaining
  corner (a raw `&` inside a password followed by a listed word) shows only that word, which is acceptable.
- `openspec validate devdata-teardown-commands --strict`: "is valid".
- The unchanged decisions (D1, D3 to D11) still fit the contract: `exists` answers, exit codes, newest first, and running in
  the worktree without servers.

### Stated selection criterion

"Goals: never a false `absent`; never delete a row the run did not record; never print a connection value."
For D2: "It is used only to prove which server the runs use."

### Prior change requests

skeptic-design-1.md, verbatim:

> 
> 1. **D7 deadlocks on the ordinary write-back loop.** Take one account with: dataset source S, pipeline P on S with output
>    O, dashboard D holding a form panel (which submitted a row to S) and a panel showing O. All recorded. I seeded exactly
>    this and counted each rule's trigger:
>    - D is refused: one `dataset_rows` row outside its closure would get `submit_panel_id` set to NULL;
>    - P is refused: it reaches a `panels` row, which is not in its list;
>    - S is refused: it reaches a `pipeline_roots` row, which is not in its list.
> 
>    No pass makes progress, so teardown always fails and the worktree is kept. A plain `DELETE` of D was harmless: the
>    dataset row stayed, with the provenance column NULL, which V149's comment says is the purpose of that key.
> 
>    Required: a SET NULL change must not refuse in this case. Simplest, and preferred: drop the SET NULL refusal from D6
>    and D7 altogether. All such keys are provenance or link annotations (`submit_*`, `triggered_by_*`,
>    `access_credential_id`, `payload_id`), no row is deleted, and it is what the product does. If you keep it for rows of
>    another owner, define how the owner of an owner-less row (`dataset_rows`) is found, and allow the same-owner case.
>    Update the spec requirement ("or a row outside that set would be changed"), D6's last paragraph and task 3.3 to match.
>    Add this seed as a selftest case: recorded in creation order, all of it is gone after the passes.
> 
> 2. **D6's claim that two interlocked users "clear each other" is false when the interlock is mutual, and task 3.4 can be
>    read as requiring it.** One direction works. If A has a row on B's dashboard and B has one on A's (a
>    `user_dashboard_zoom` row or a panel each way), rule 3a refuses both, forever. The same happens with mutual SET NULL
>    links if that rule stays. Either resolve it or state it: say in D6 and the doc that a mutual ownership interlock is a
>    loud, permanent refusal and what the operator does. Reword 3.4 to the one-way interlock in both recording orders, and
>    add a mutual case that asserts the chosen outcome.
> 
> 3. **A pipeline with an alert rule can never be torn down.** `alert_rules.target_output_id` and
>    `alert_events.target_output_id`/`alert_rule_id` cascade from the pipeline's outputs, are not in D7's `pipeline` list,
>    and `alert-rule` is not a kind, so no later pass can help. The rule cannot outlive the run's own pipeline. Add both
>    tables to the list (the owner check still applies), or record in D7 and the doc why this is refused and the way out.
> 
> 4. **One reachable false `absent` is not disclosed.** The id names a database but not a server. The lane rules allow a
>    run its own cluster on another port. A row recorded there as `helio_hel<N>/<uuid>` or `helio/<uuid>` is looked up on
>    5432 and reads `absent`, while its row still exists. No mechanism is asked for: state in D1/D4, Risks and
>    `docs/dev-data-teardown.md` that an id always means the server on localhost:5432, that rows in a cluster the run
>    starts itself must not be recorded, and that the run deletes that cluster itself. Qualify the spec's "never answers a
>    false absent" the same way.
> 

- skeptic-design-1.md #1, drop the SET NULL refusal: RESOLVED (D6 step 3, "A SET NULL key never refuses").
- skeptic-design-1.md #1, spec, D6 and task 3.3: RESOLVED (the spec speaks only of rows the delete would remove; 3.3 lists
  cascade refusals only).
- skeptic-design-1.md #1, selftest case: RESOLVED (task 3.4 (a); spec scenario "come away in passes").
- skeptic-design-1.md #2, state the mutual interlock and the way out: RESOLVED (D6 last paragraph; task 2.7).
- skeptic-design-1.md #2, reword 3.4 and add a mutual case: RESOLVED (3.4 (b) and (c)).
- skeptic-design-1.md #3: RESOLVED (`alert_rules` and `alert_events` in D7's `pipeline` list; 3.4 (d)).
- skeptic-design-1.md #4, state the localhost:5432 limit: RESOLVED (D1 in full; task 2.7 lists the rule for the doc. Risks
  does not repeat it, which loses nothing).
- skeptic-design-1.md #4, qualify the spec: RESOLVED (the `exists` requirement, "SHALL NOT be recorded").

skeptic-design-2.md: CONFIRM, no change requests.

skeptic-design-3.md, verbatim:

> 
> 1. **The spec forbids what D2 now requires.** The spec says the script "MUST NOT print any part of the connection
>    setting". D2 says a refused parameter is named. A parameter name is part of the setting, so a correct implementation
>    breaks the spec. Change the spec to allow exactly this: no value from the setting, and nothing else from it either,
>    except the name of a refused parameter when that name is in the script's fixed list; any other is "unknown". Cover the
>    repeated-parameter refusal by the same rule. Task 2.7's doc must say the same (the staged doc line 53 says
>    "No message carries any part of the setting").
> 
> 2. **D2's credential precedence is the reverse of the backend's.** D2 says `user` and `password` "only fill in
>    credentials that `DB_USER` and `DB_PASSWORD` don't give". The backend passes `DB_USER`/`DB_PASSWORD` as connection
>    properties, and the driver lets the URL win: with properties `dbuser`/`dbpass`, `?user=urluser&password=...` resolved
>    to `urluser` and the URL's password. This is live here, because the setting now carries credentials and lanes
>    export `DB_USER` separately (`docs/feature-flags.md:122`): the script would pair the exported role with the URL's
>    password, or use a role the backend does not. The result is a loud login failure or a refusal, never a wrong answer,
>    but it makes a legitimate teardown fail and keeps the worktree. Say that a URL parameter, when present, wins over
>    `DB_USER`/`DB_PASSWORD`, each on its own.
> 
> 3. **The new behaviour has no planned test, and the tasks read as done.** Section 3 plans nothing for:
>    - acceptance: `user`, `password` and `sslmode` together, in more than one order, on both verbs' path, with a
>      percent-encoded password that logs in on the password-checking test cluster;
>    - precedence, as in item 2;
>    - naming: a listed name is shown; an unlisted sentinel name is reported as "unknown" and its text appears nowhere;
>      the values of refused, repeated and accepted parameters appear nowhere;
>    - malformed percent-encoding in the password: a fixed-text error.
>    Also, 3.6 lists "percent-encoding" as refused without D2's exception for the password's value. Add these cases to 3.6
>    and 3.11, and a mutation for the name list to 3.12. Untick 2.1, 2.7, 3.6, 3.11 and 3.12, whose ticks describe the old
>    D2 (the staged selftest still asserts that `password=` is refused).
> 

- skeptic-design-3.md #1, spec allows a listed name and nothing else: RESOLVED (spec, "except the name of a refused or
  repeated parameter when that name is in the script's fixed list; any other is "unknown"").
- skeptic-design-3.md #1, repeated parameters: RESOLVED (same sentence; D2 says "refused or repeated").
- skeptic-design-3.md #1, the doc says the same: RESOLVED at plan level (the spec binds the doc and 2.7 is unticked). The
  staged doc is still wrong; see the notes.
- skeptic-design-3.md #2: RESOLVED (D2, "from the URL's `user` and `password` parameters, else from
  `DB_USER`/`DB_PASSWORD` ... each on its own"; confirmed against the driver above).
- skeptic-design-3.md #3, acceptance: RESOLVED (3.6, "Accepted: ...", both verbs, more than one order, a percent-encoded
  password that logs in).
- skeptic-design-3.md #3, precedence: RESOLVED (3.6, last sentence).
- skeptic-design-3.md #3, naming: RESOLVED (3.11).
- skeptic-design-3.md #3, malformed encoding: RESOLVED (3.6; "fixed text" in D2).
- skeptic-design-3.md #3, the percent-encoding exception in 3.6: RESOLVED ("outside the password's value").
- skeptic-design-3.md #3, mutation for the name list: RESOLVED (3.12, precedence included).
- skeptic-design-3.md #3, untick five boxes: RESOLVED (all five unticked).

### Criterion drift

Unchanged. The goals and the stated purpose of the setting are word for word the same.

### Verdict: CONFIRM

### Non-blocking notes

- The staged `docs/dev-data-teardown.md` line 53 ("No message carries any part of the setting") contradicts the spec, and
  its description of the accepted setting near line 50 follows the old D2. Both must change under task 2.7. The comment at
  the top of `scripts/dev-data/target.cjs` is only about values, so it stays true. The final gate will check the doc.
- The doc should say in one line which parameters are accepted and that a URL credential wins over `DB_USER`/`DB_PASSWORD`.
- D2 leaves an empty `password=` open. The driver takes it as an empty password, not as a fallback to `DB_PASSWORD`.
  Follow the driver, or refuse it; both are loud.
- D2 refuses a raw `#` in a password, but the driver accepts it as a plain character. The refusal is safe and loud. Its
  message should say that the character must be percent-encoded, without showing the value.
- `measurements.md` m03 lists `password=` among the red cases. Rewrite that row when 3.12 is redone, and re-run the setting
  mutations m01 to m06, because the parser changes.
- If 4.1 is refused again, that result reopens D2; it is not a footnote.
- D2 and the spec requirement have badly wrapped lines after the edit.
