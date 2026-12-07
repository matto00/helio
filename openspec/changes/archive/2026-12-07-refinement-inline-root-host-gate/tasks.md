## Standing Constraints

- [C1] Never read/cat/grep/source/print any .env file or scripts/concertino/.concertino.env; no env-dumping commands; no /proc/*/environ.
- [C2] Quoted heredocs only (<<'EOF'); file edits via separate Write/Edit calls (tasks.md checkboxes included); no python/perl/sed in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh; stop every fixture server/load generator by exact PID before handing back.
- [C4] sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`; jest 3 workers; Playwright 2 workers total.
- [C5] Bash timeout 600000; sbt in shards that finish under it; no shell pipes/redirects on test runs.
- [C12] Red first with mutations; commit the red run as .txt before implementation code.
- [C13] Scratch and tool output in the main checkout's .concertino/scratch/HEL-2007/ only.
- [C14] Lane-private DB helio_hel2007 (JDBC form with ?user=$USER) for anything touching a DB.
- [C15] Reuse HostKey/UserTypedHosts/SavedHostLookup/AssistantConnectionGate decision/AssistantTlsConsent; never copy or reword the HEL-2011 consent phrases.
- [C16] Avoid files HEL-2003 (query-count test helpers) and HEL-2001 (WeightedReadPool/DefaultReadPools, SourceRows* specs) edit.
- [C17] Any file this PR creates or grows past ~400 lines is split in this PR.

## 1. Red tests

- [x] 1.1 Add a deterministic refinement egress spec (scripted ClaudeTransport, no API key, request-counting local REST fixture and SQL accept-counting socket reached through a NAMED test hostname via the existing resolveHost/isBlocked/sqlResolveHost seams) covering design D7's cases, every 0-request case paired with a positive control differing only in the admitting factor; run it, record and commit the red run as .txt evidence.
- [x] 1.2 Add a wiring-level test that a saved host is admitted through the ACTUALLY WIRED RefinementService (ApiRoutesServiceWiring), red before the wiring change.

## 2. Shared helpers (behaviour-preserving)

- [x] 2.1 Factor the host decision out of AssistantConnectionGate so checkRest/checkSql keep their messages and a second caller can reuse the decision.
- [x] 2.2 Factor the pipeline-create inline-root walk out of AssistantPatchSetGate into a shared helper; assistant gate behaviour/messages unchanged.
- [x] 2.3 Add a text-sequence entry point to UserTypedHosts and AssistantTlsConsent (existing functions delegate to it); widen visibility minimally.

## 3. Refinement gate

- [x] 3.1 Add RefinementPatchSetGate (TLS consent first, then host; first refused root; refinement-worded, value-free messages that read correctly to the model and to the user in the drawer, per design D5; AssistantTlsConsent.RefusalMessage is not reused).
- [x] 3.2 RefinementService: compute user text from displayTurns (role user) + request.message; inject SavedHostLookup (default Empty), load lazily and fail closed; run the gate before preview in parseAndValidate.
- [x] 3.3 Move the RepositorySavedHostLookup val ABOVE refinementServiceOpt in ApiRoutesServiceWiring (shared name, used by both services) and pass it to RefinementService; a null lookup must fail loudly, never be absorbed as "empty".
- [x] 3.4 Add the one-line inline-root host/tlsMode guidance to the refinement prompt.

## 4. Verify

- [x] 4.1 Run the new specs green; run each design D7 mutation (gate call removed: red on injected REST, injected SQL and insecure-without-consent specifically; SQL host check skipped; TLS check skipped; apiHistory instead of display turns; SavedHostLookup.Empty wired; old declaration order) and record that each turns a test red.
- [x] 4.2 Run the refinement, assistant gate/connection/TLS-consent and patch-set preview specs green.
- [x] 4.3 Check file lengths of every touched file (none created or grown past ~400 lines).
