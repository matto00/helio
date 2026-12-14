# HEL-2052: Seed an Output panel in the leak-table rows for the panel ask route

## Description

The existence-leak test table has two rows for the panel ask route (`POST /api/dashboards/:id/panels/:panelId/ask`).
Both rows seed a text panel. A text panel is refused before the dashboard access check matters, so these rows still
pass if the dashboard access check is removed. HEL-2031's mutation run showed it: with the check removed, the leak
spec still passed. Only `AskPanelScopeSpec` caught it.

## Acceptance criteria

- [ ] At least one leak-table row for the panel ask route seeds a panel that binds a live Output.
- [ ] Removing the dashboard access check from the panel ask route makes the leak spec fail. Show the failing run
  (red first), then the passing run.

## Agent notes

The rows are in `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala` and run under
`ExistenceNotLeakedRoutesSpec`. The mutation evidence is HEL-2031's `mutations.txt` (M2), in
`.concertino/runs/HEL-2031/evidence/`.

origin_kind: followup
origin_ticket: HEL-2031

## Driver constraints (binding on every role)

- Red first: with the dashboard access check removed from the panel ask route, show the CURRENT leak spec passes
  (vacuous), then add the Output-panel row(s), show they FAIL under the same mutation, and pass with the check restored.
  Commit the red output as `.txt`.
- The new row must be refused at the access check (404), not by a missing model key (503) or a tier gate (403). If a
  row would need a model call to reach the check, say so rather than stubbing past the check.
- sbt: `nice -n 19 sbt -J-Xmx3g`, `testOnly` in shards under the 600000 ms Bash timeout; lane DB only.
- Never read/cat/grep/source/print any `.env` file or `scripts/concertino/.concertino.env`; no env-dumping commands
  (env, printenv, set, export -p, /proc/*/environ).
- Quoted heredocs only (`<<'EOF'`). No pkill/pgrep/killall; exact PIDs only.
- File edits via separate Write/Edit calls; no python/perl/sed in-place edits; no pipes/redirects on test runs.
- Scratch only in `/home/matt/Development/helio/.concertino/scratch/HEL-2052/`; follow-up-relevant evidence in
  `/home/matt/Development/helio/.concertino/runs/HEL-2052/evidence/`.
- Any file this PR creates or grows past ~400 lines is split in this PR.
- No prod, no release, no concertino sync, no MCP deploy. No claude.ai session link in commits/PR.
