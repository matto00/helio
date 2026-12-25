## Skeptic Report: design gate, round 1 (shortened)

Reviewed at `c150c80cd8b7e280230e60391283bfe1d7315e38`. Shortened by the orchestrator; the full report is kept with the run's evidence.

### Verdict: REFUTE

1. D2 and D6 disagreed on whether a connection may be reused after a driver error that a cleanup step swallowed. State one rule.
2. The connect proofs must raise their error inside the real drivers after the TCP connect, for both dialects; the running-backend check
   must also run without D5's setting.
