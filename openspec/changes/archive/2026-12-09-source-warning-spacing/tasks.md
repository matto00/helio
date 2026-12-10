## Standing Constraints

- [C1] Never read/print any .env file or env-dumping command; start servers only via start-servers.sh with the lane DATABASE_URL in the same command.
- [C2] Quoted heredocs only; separate Write/Edit calls per file edit; no sed/python/perl in-place edits.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop-servers.sh for servers.
- [C4] jest 3 workers, Playwright 2 workers, nice -n 19; Bash timeout 600000.
- [C12] Red first with mutations; commit the red run as .txt before implementation.
- [C13] Scratch only in the main checkout's .concertino/scratch/HEL-2010/.
- [C14] Lane DB helio_hel2010 (jdbc:postgresql://localhost:5432/helio_hel2010?user=$USER) for servers, Playwright, cleanup.
- [C15] Do not touch SourceListTable.tsx; frontend CSS/markup only.

### Tests (red first)

- [x] 1.1 Measure current computed boxes (panel, settings form, add-source modal SQL tab; 1280 + 390; light + dark); save as before-measurements.txt
- [x] 1.2 Write e2e/ Playwright spec (seeding per design.md Decision 4) asserting the 12 px actions→warning gap for both warnings 16/16 px around the TLS warning in the settings form, 8/8 px in the add-source modal (+ unchanged gaps)
- [x] 1.3 Run it red against unchanged CSS; commit the red output as .txt

### Frontend

- [x] 2.1 Add the panel-slot `--space-3` gap between the open settings form and either warning (design.md Decision 1)
- [x] 2.2 Remove the TLS warning's outer margin; 16/16 px in the settings form; modal becomes 8/8 px with no modal CSS change (Decision 2)
- [x] 2.3 (not done: left for the PR body, the paging warning keeps its flex-wrap) Shared warning-surface class only if small and behaviour-preserving (Decision 3); else list in PR body

### Verification

- [x] 3.1 Spec green at desktop and phone widths; each CSS change mutated back individually turns its assertion red
- [x] 3.2 After-measurements + screenshots in both themes and widths committed; visual cohesion checked vs DESIGN.md
- [x] 3.3 Lint, typecheck, format, existing SqlTlsWarning/EditSourceSettings/SourceDetailPanel jest tests green

### Tests (fold-in, owner 2026-12-08)

- [x] 4.1 Add a pending-save ConfirmInline case to e2e/hel2010-source-warning-spacing.spec.ts (confirm row → warning == 12 px)
- [x] 4.2 Show it red with the adjacency rule removed (commit the raw output as .txt), restore, green at 1280 and 390
