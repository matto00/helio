- `.github/workflows/ci.yml` — workflow-level low-speed `env` for git; the `frontend` job runs `check:ci-checkout-stall`
- `.github/workflows/e2e-slow.yml` — the same workflow-level `env`
- `package.json` — script `check:ci-checkout-stall` (guard, then self-test)
- `scripts/check-ci-checkout-stall.mjs` — guard: no job in either workflow can check out without the limit
- `scripts/check-ci-checkout-stall.selftest.mjs` — each rule broken once, and the runner's git against a silent loopback server

Evidence notes:

- `evidence/busy-machine.txt` holds only the live-case lines, the summary line and the exit status of each run, not the
  whole output.
- `evidence/paused-node.txt`: the self-test's node process paused 3 s while git runs, before (commit 98852437) and after
  removing the request count from the verdict.
