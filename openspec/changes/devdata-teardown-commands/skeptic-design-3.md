## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Scope: the reopened D2. Reviewed at HEAD 1ea65fab4 plus the uncommitted edits to design.md, spec.md and tasks.md. The
staged implementation follows the old D2 and is not judged here. No secrets file was read and no database was touched.

### What I verified (with evidence)

- What changed: `git diff 1ea65fab4` shows D2, one spec requirement, and task 3.6. It also shows every box in sections
  1 to 3 of tasks.md ticked.
- Redirect: none found. I ran the backend's own driver (`org.postgresql.Driver.parseURL`, pgjdbc 42.7.13) on synthetic
  URLs. `user`, `password` and `sslmode` left host, port and database alone. `?password=a&host=evil` gave host `evil`:
  the driver splits on `&`, so a parser that splits the same way sees `host` and refuses it. The driver also honours
  `?PGHOST=evil&PGPORT=1`; D2 refuses that as "any other parameter". A percent-encoded name (`%68ost`) has no effect in
  the driver and is refused by D2.
- False `absent`: none opened. The connection still goes to a fixed loopback address on 5432, D3 still runs on the
  server, and the new parameters choose only a login. A wrong login is an error. Superuser is still required, so RLS
  cannot hide a row.
- `sslmode` ignored: safe on a pinned loopback. A server that insists on TLS gives an error.
- Naming a refused parameter from a fixed list: safe in substance. The output can only be a word from a public list, or
  "unknown". The worst case is an unescaped `&` inside a password followed by a listed word, which shows that one word.
- This lane's setting: `env-keys.cjs` (key names only) shows `DATABASE_URL` and no `DB_USER` or `DB_PASSWORD` in
  `backend/.env`. Credentials in the URL are a documented form (`helio-env-vars` SKILL.md line 83), so accepting
  `password` is the right correction. Whether it is enough is known only after task 4.1 runs again.

### Stated selection criterion

"Goals: never a false `absent`; never delete a row the run did not record; never print a connection value."
For D2: "It is used only to prove which server the runs use."

### Prior change requests

All four are in skeptic-design-1.md, quoted verbatim:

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

- skeptic-design-1.md #1:
  - drop the SET NULL refusal: RESOLVED (D6 step 3, "A SET NULL key never refuses").
  - spec, D6 and task 3.3: RESOLVED (the spec names removed rows only; 3.3 lists cascade refusals only).
  - selftest case: RESOLVED (task 3.4 (a)).
- skeptic-design-1.md #2:
  - state the mutual interlock and the way out: RESOLVED (D6 last paragraph; task 2.7).
  - reword 3.4 and add a mutual case: RESOLVED (3.4 (b), (c)).
- skeptic-design-1.md #3: RESOLVED (`alert_rules`, `alert_events` in D7's `pipeline` list; 3.4 (d)).
- skeptic-design-1.md #4: RESOLVED (D1 and the spec's `exists` requirement; task 2.7 lists the localhost:5432 rule. Risks
  does not repeat it, but D1 states it in full).
- skeptic-design-2.md: CONFIRM, no change requests. Its note "that result must reopen D2, not only be reported" was
  followed.

### Criterion drift

Unchanged. The accepted set is wider, but the goals and the purpose of the setting are the same.

### Verdict: REFUTE

The approach is sound: accepting these three parameters opens no redirect, leak or false `absent`. The changed text has
three small defects that would make an implementer or evaluator go wrong. All are plan-text fixes.

### Change Requests

1. **The spec forbids what D2 now requires.** The spec says the script "MUST NOT print any part of the connection
   setting". D2 says a refused parameter is named. A parameter name is part of the setting, so a correct implementation
   breaks the spec. Change the spec to allow exactly this: no value from the setting, and nothing else from it either,
   except the name of a refused parameter when that name is in the script's fixed list; any other is "unknown". Cover the
   repeated-parameter refusal by the same rule. Task 2.7's doc must say the same (the staged doc line 53 says
   "No message carries any part of the setting").

2. **D2's credential precedence is the reverse of the backend's.** D2 says `user` and `password` "only fill in
   credentials that `DB_USER` and `DB_PASSWORD` don't give". The backend passes `DB_USER`/`DB_PASSWORD` as connection
   properties, and the driver lets the URL win: with properties `dbuser`/`dbpass`, `?user=urluser&password=...` resolved
   to `urluser` and the URL's password. This is live here, because the setting now carries credentials and lanes
   export `DB_USER` separately (`docs/feature-flags.md:122`): the script would pair the exported role with the URL's
   password, or use a role the backend does not. The result is a loud login failure or a refusal, never a wrong answer,
   but it makes a legitimate teardown fail and keeps the worktree. Say that a URL parameter, when present, wins over
   `DB_USER`/`DB_PASSWORD`, each on its own.

3. **The new behaviour has no planned test, and the tasks read as done.** Section 3 plans nothing for:
   - acceptance: `user`, `password` and `sslmode` together, in more than one order, on both verbs' path, with a
     percent-encoded password that logs in on the password-checking test cluster;
   - precedence, as in item 2;
   - naming: a listed name is shown; an unlisted sentinel name is reported as "unknown" and its text appears nowhere;
     the values of refused, repeated and accepted parameters appear nowhere;
   - malformed percent-encoding in the password: a fixed-text error.
   Also, 3.6 lists "percent-encoding" as refused without D2's exception for the password's value. Add these cases to 3.6
   and 3.11, and a mutation for the name list to 3.12. Untick 2.1, 2.7, 3.6, 3.11 and 3.12, whose ticks describe the old
   D2 (the staged selftest still asserts that `password=` is refused).

### Non-blocking notes

- pgjdbc decodes `+` in a value as a space; `decodeURIComponent` does not. A password with a raw `+` would fail to log in,
  loudly. Decode as the driver does, or say so in the doc.
- State the value grammar in D2: anything but `&` for `password`, a plain word for `user` and `sslmode`, names
  case-sensitive, a name with no `=` refused.
- A decoded password with a NUL makes `spawn` throw an error that quotes the value. The entry's catch-all already
  replaces it with fixed text; keep it that way.
- Include `PGHOST`, `PGPORT` and `PGDBNAME` in the known-name list; the driver honours them as URL parameters.
- If 4.1 is refused again, the named parameter must reopen D2 once more. An "unknown" result goes to the owner.
