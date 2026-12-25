## Skeptic Report: final gate, round 1 (shortened)

Reviewed at `a8d7ab96e140228c11b321982bed974b41a0b55a`, against base `c150c80cd8b7e280230e60391283bfe1d7315e38`. Shortened by the
orchestrator; the full report is kept with the run's evidence.

- Every set of one to three failing driver calls on a pooled read was tried: each read ended as an ordinary failure, every rows claim
  came back, and no such connection was reused.
- Checked against a running backend: connection test, inference, refresh, preview and a pipeline run give
  the usual error texts.
- Login methods, the egress guard and runtime failures behave as on the base.

### Verdict: CONFIRM

Note: a driver error while the connection test closes its statement fails the test with the usual text; the connection is closed.
