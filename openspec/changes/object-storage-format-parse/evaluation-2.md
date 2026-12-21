## Evaluation Report — Cycle 3 (evaluation-2.md)

Reviewed commit d86eceb8558bdd37db8a5720ad67a0efa994dabf against a7ba9e3e5 (origin/main, re-fetched, unmoved). I read 706771865..d86eceb85 in full; the rest of the change was reviewed in evaluation-1.md.

### Phase 1: Spec Review — PASS
Issues: none. "SHALL NOT throw" and "leave no process or temporary file behind" now hold under repeated interrupts. Every parent-side output bound has a test and a mutation (C3). The last stale 2 GiB statement is corrected (C4). No scope creep in the new commit.

### Phase 2: Code Review — PASS

The four change requests:

| Request | My check | Result |
|---|---|---|
| CR 1 interrupts | 60 parses, 30 with interrupts repeated every ~20 microseconds until return | 0 thrown, 0 temp dirs, 0 processes, interrupt flag kept, slowest return 7 ms |
| CR 2 parent output checks | removed the value budget, row cap and cell cap | each turns its own test red |
| CR 3 shared /tmp race | formats specs at `HEL924_TEST_GROUP_CONCURRENCY=4`, three times | 83 of 83 each time (was 3 of 3 runs red); removing the temp-dir delete still turns 7 tests red |
| CR 4 stale doc | read the line | says 3 GiB |

Suggestions 1 and 2 are also done; checking only the top exception for out-of-memory now turns a test red.

Can the uninterruptible wait hang the caller? No. `awaitExit` uses a fixed monotonic deadline, so interrupts do not extend it. I called it on a process nobody killed, under a constant interrupt storm: it returned after 2,001 ms with the flag set. A child that survives SIGKILL costs at most two such waits, about 4 s.

Gates I ran at this head:

| Gate | Result |
|---|---|
| `domain.engine.*`, `services.sources.*`, `domain.connectors.*` | 3,881 passed, 13 cancelled, as many as at the last commit |
| `npm test` | 1,384 root + 13,480 frontend passed |
| the 34 hook steps between lint and `npm test` | all exit 0 |
| root `eslint .` | fails only in gitignored `scripts/concertino` (CON-313); the skipped hook is disclosed in the commit |
| image built from this head, then removed | MaxHeapSize 1610612736 at `-m 3g`; snappy and zstd `rows=3`; a hostile file gives the limits message |

Issues: none.

### Phase 3: UI Review — N/A
No changed file matches the UI triggers. No servers started.

### Overall: PASS

### Non-blocking Suggestions
1. No spec pins the 2 s bound of `awaitExit`; a change that dropped its deadline would pass today, because a killed child exits at once. MINOR.
2. The executor's mutation of the wait in `runHoldingSlot`'s `finally` stays green (evidence 7.2, finally-path). That wait is a backstop the other two paths normally make unnecessary, so I accept it. MINOR.

### Unproven
- The new CI step has not run on GitHub. Its commands, and its failure on a bad read, were proved locally.
- I did not run the full backend `testFull`. The route, first-run and draft-preview specs (519) passed at 706771865 and were not repeated; the new commit's only production changes are in `ParquetChildProcess`, plus two comments.
