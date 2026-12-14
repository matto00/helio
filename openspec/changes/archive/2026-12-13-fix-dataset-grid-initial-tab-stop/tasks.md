## Standing Constraints

None promoted at the design gate.

## 1. Root cause

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci`; run the test file unmodified with 3 workers and record timing.
- [x] 1.2 Write a red probe that reproduces 0 `tabindex="0"` cells with rows rendered (render-commit observer and/or
      niced CPU contention, at most 3 workers; stop every load process by exact PID).
- [x] 1.3 Record the confirmed root cause with evidence (`.txt` in the change dir) and commit the red probe before any
      implementation code.

## 2. Fix

- [x] 2.1 Fix at the confirmed cause per design.md D2 (product fix if a rows-without-tab-stop commit exists; test
      wait on the guaranteed condition otherwise). No timeouts or retries.
- [x] 2.2 Keep page-change and row-delete re-default behaviour; check every `activeCell` reader.

## 3. Verification

- [x] 3.1 The red probe is green after the fix; save the run as `.txt` evidence.
- [x] 3.2 `DatasetRowGridFocusAndConflict.test.tsx` passes at least 20 repeated runs with `--maxWorkers=3` under niced
      CPU load; state the count. Stop every load process by exact PID.
- [x] 3.3 All DatasetRowGrid*.test.tsx files and shared `DataGrid*` tests pass; lint, typecheck, format pass.
- [x] 3.4 No file created or grown past ~400 lines.
