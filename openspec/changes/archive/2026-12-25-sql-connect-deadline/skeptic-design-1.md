## Skeptic Report: design gate, round 1 (shortened)

Reviewed at `a1e7600e23901df9bb149ad96937c10c231d97c7`. Shortened by the orchestrator; the full report is kept with the run's evidence.

The mechanism (closing the attempt's own sockets, running two login steps on helper threads) was checked against both drivers' sources and with a loopback prototype.

### Verdict: REFUTE

1. Pipeline previews and source samples use the same engine entry as runs. Decide their limit and name it in the texts.
2. Give the two login methods separate helper pools. A step still waiting for a thread when its limit passes must never start; test both.
3. Keep raw prototype output with the run's evidence, not in the change folder.
