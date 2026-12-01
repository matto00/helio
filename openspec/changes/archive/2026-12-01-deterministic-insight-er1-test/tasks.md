## Standing Constraints

- [C1] Never read, print, copy or source any .env file; never run env-dumping commands; `.concertino.env` is read only by scripts.
- [C2] Quoted heredocs only (`<<'EOF'`); no pkill/pgrep/killall, exact PIDs only; sbt `-J-Xmx3g`, `nice -n 19`, Bash timeout 600000.
- [C3] Lane-private DB `helio_hel1918` (`jdbc:postgresql://localhost:5432/helio_hel1918`, DB_USER=$USER) for every DB-touching run.
- [C4] CPU-pressure probes: at most 3 extra busy workers, `nice -n 19`, stopped by exact PID.
- [C5] Scratch in the main checkout's `.concertino/scratch/HEL-1918/`; red/mutation evidence committed as `.txt` in the change dir.

## 1. Probe

- [x] 1.1 Replay the attempt-1 CI prompt (no live run): old :288 assertion fails while cited `amount` values are {10, 20}; commit the red output as `.txt`
- [x] 1.2 Run the unmodified spec file repeatedly under bounded CPU pressure (state the count); record any non-substring failure and stop to report it if one appears

### Tests

- [x] 2.1 Add a spec helper returning the set of `value`s of citations with `field == "amount"` from the `<insight_data>` JSON; verify via 2.2
- [x] 2.2 Rewrite :222 -> {500,600}, :288 -> {10,20}, :298 -> {111,222}, :318 -> {901,902} as exact-set checks; full spec file green
- [x] 2.3 Mutations per design Decision 4: (a) red on rewritten :288, (b) red on :297, (c) replayed prompt: old include vacuous, new set check red; each names its red file:line, reverted, `.txt`
- [x] 2.4 Determinism: full spec file repeated N>=30 times under <=3 nice'd CPU burners, all green; record count and output as `.txt`
- [x] 2.5 `sbt testFull` shard covering `com.helio.services.insights` green; scalafmt/code-quality gates green
