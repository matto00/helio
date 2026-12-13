## Standing Constraints

- [C1] The red is the per-principal guard on the unmodified layout's natural traffic; an induced budget burn is
  supplementary evidence only
- [C2] Rate-budget guards are per principal (context-scoped counter, seeding through cleanup), never per test

## 1. Probe (root cause before any fix)

- [x] 1.1 Read the CI logs/traces of all four failures (run 49032421961 job 150819314394; PR #1443's failed e2e leg 1;
  PR #1445 job 150875728760; run 49053094522 job 150886537532) and record, per failure, the submit request's status
  and body and the owner principal's charged `/api` count in its limiter window; verify by a `probe-ci.txt` evidence
  file naming each run and its finding (429 or not). Any non-429 failure is re-diagnosed before 2.x (design D1).
- [x] 1.2 Confirm the product behaved correctly on the refused submit (alert region carries the error, status empty)
  from the trace DOM snapshot; verify by recording the alert text in `probe-ci.txt`.

## 2. Red (natural traffic, design D2)

- [x] 2.1 Add the per-principal context counter guard (design D4: worst window <= MAX_WINDOW_TARGET, zero 429s,
  attached before seeding through cleanup) to the UNMODIFIED test layout, run the FULL spec file against the lane stack
  (lane DB `helio_hel2109`, ports from workflow-state.md), and commit the red output as `.txt` before any fix; verify
  the red shows the owner principal over budget, with the rate (N/N runs).

## 3. Fix

- [x] 3.1 Redistribute to one fresh principal per page-driving test (shared seeding helper; the live-region test's
  principal owns its dashboard and form), keep the measurer as an editor grantee, mark the route-fulfilled submit
  uncharged, and assert the real submit's response is 2xx before the status text; no timeout increases; verify by the
  full spec file passing with every principal's guard green.
- [x] 3.2 Have the seeding helper return everything it created and delete it all in dependency order (dashboard,
  pipeline, sources) inside each principal's guarded budget, asserting every cleanup call is 2xx (design D5); verify a
  forced refusal (mutation) makes the cleanup assertion fail, then revert the mutation.
- [x] 3.3 Keep every file this change creates or grows under ~400 lines (split behaviour-preserving if needed);
  verify by `wc -l`.

## 4. Green

- [x] 4.1 Run the full spec file repeatedly after the fix (e.g. `--repeat-each 5`, within 2 Playwright workers, with
  the load stated in the evidence: none for the guard red, which is load-independent, plus one run under a named
  `nice`d CPU load stopped by exact PID afterwards) and record the pass rate (N/N) and per-principal worst windows as `.txt` evidence;
  verify zero 429s.
- [x] 4.2 Run lint, typecheck and format on the changed e2e files; verify each exits zero.

## 5. Delivery notes

- [x] 5.1 Write the PR-body text stating the root cause, the red/green rates, and that the C11 candidate-flake line
  for `hel1819-form-live-region-gap:201` is obsolete so the driver removes it, plus the out-of-scope observation that
  each dashboard load fetches each form's source schema twice (for follow-up triage); verify the text is in
  `pr-notes.md` in the change dir.
