## Skeptic Report: design gate, round 2 (shortened)

Reviewed at `a1e7600e23901df9bb149ad96937c10c231d97c7`. Shortened by the orchestrator; the full report is kept with the run's evidence.

- All three requests of round 1 are resolved.
- Which servers and settings can log in stays as it is, except above the iteration cap and where the deadline ends the attempt.
- The helper pools are bounded and separate; a full pool gives an ordinary failed connection at the deadline.
- No credential reaches a log or an exception message from a helper thread.

### Verdict: CONFIRM

Notes for the implementation: submit steps as futures without interrupting them, let the pools grow to their limit and shrink when idle, restore the helper
thread's class loader, and name a boundary test for the iteration cap.
