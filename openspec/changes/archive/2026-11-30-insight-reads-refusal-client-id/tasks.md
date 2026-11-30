## Lane constraints (driver brief; binding on every agent, see the orchestrator's spawn prompt for the full text)

- C1 never read/print any .env (scripts may read scripts/concertino/.concertino.env, never print it); no env dumps.
- C2 quoted heredocs only; C3 no pkill/pgrep/killall, exact PIDs, stop servers with stop-servers.sh.
- C4 jest 3 workers, Playwright 2 workers total, sbt -J-Xmx3g, nice -n 19; C5 Bash timeout 600000, small sbt shards.
- C12 red first, mutations, full spec files; commit red output as .txt before implementation.
- C13 scratch in the MAIN checkout's .concertino/scratch/HEL-1895/; C14 lane DB helio_hel1895 exported on every run.

## Standing Constraints

### Backend

## 1. Backend: draft key in the insight-reads refusal

- [x] 1.1 Add a DB-backed draft-save route spec (new file, e.g. `DraftSaveInsightReadsRefusalSpec.scala`, modelled on
  `DraftSaveLaneRefusalSpec.scala`) with: (a) created insight Output (clientId) whose reads name an unknown id: 400
  names the clientId and the set of UUIDs in the message equals the request's own reads ids (the minted id cannot
  appear); (b) existing insight Output edited to
  read another insight: 400 names both by stored id (guard, green on main); nothing written in either. Commit the red
  run (.txt) on main's code: (a) red.
- [x] 1.2 D1: `readsOk` message uses the draft key, `InsightReadsCheck.check` keeps the resolved id. Zero net lines in
  `DraftDiff.scala`. 1.1 green; mutation (message back to `id`) turns (a) red. Run the whole `DraftDiffSpec`,
  `DraftSaveApiSpec` and the new spec files.

### Frontend

## 2. Frontend: Output names in the refusal notice

- [x] 2.1 Jest (`draftSaveRequest.test.ts`, `PipelineDraftNotices.test.tsx`): (a) an existing Output's id in the
  message becomes its draft name; (b) an Output the draft deleted gets its saved name; (c) a created Output's client id
  becomes its name (guard, green on main); (d) an Output subject yields the `Couldn't save Output "<name>": ` prefix;
  (e) a step subject keeps `Couldn't save step`; (f) an unknown id stays verbatim; (g) the HEL-1542 case `outputs[$i]: nodeStepId '<sid>' ...` still yields a
  step-kind subject (guard). Commit the red run (.txt): (a), (b),
  (d) red on main.
- [x] 2.2 Implement D2 and D3 (`subject: {kind, name}` replaces `stepName`; grep every reader). 2.1 green. Record
  mutations: dropping existing Outputs from `knownNames` turns (a) red; dropping saved Outputs turns (b) red; forcing
  kind "step" turns (d) red.

### Verification

## 3. Verification

- [x] 3.1 Full gates (lint, typecheck, prettier, jest full spec files, sbt shards for the touched specs).
- [x] 3.2 Visual: on the running lane app (lane DB, ANTHROPIC_API_KEY empty), trigger the refusal through the UI via
  design D4's path (a) created and (b) existing insight Output (read saved Output X, delete X in the same draft,
  Save & run) and screenshot the notice in light and dark themes; evidence under
  `.concertino/runs/HEL-1895/evidence/`. No mocked/intercepted response as evidence; if the live path fails, report it.
  (The missing period before "Your draft is still here." is HEL-1894: do not fix it here.)
