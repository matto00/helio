## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: eee573c8b79a9be4026ad12c0c4176f24a24be08, base c0708b141c015ce23e7e2d58ea8a79f15209826e (resolved live).
This run reviewed the diff 049aa9255..eee573c8b. Raw output is in
`/home/matt/Development/helio/.concertino/runs/HEL-2281/evidence/.concertino/scratch/HEL-2281/eval3/`:
`specs.txt`, `replay-main.txt`, `probes3.txt`, `timing.txt`.

**HEL-2281: PASS**
**HEL-2305: PASS** (with one point on the 10 s limit, under Phase 2)

### Phase 1: Spec Review — PASS

- Change request 2 is done. "A one-time migration finished" is gone from the rule, the check's messages, its self-test
  and the design. Rule 6's note now covers only a deleted feature or a reverted change, as in the owner's words. The
  orchestrator confirmed that the third case came from the driver's instruction, not from the owner.
- Design and spec describe the stricter handling of moved lists and of invisible characters.

### Phase 2: Code Review — PASS

- Change request 1 is done. `SourceConfigEditService.scala` is in the expected list and in the classification note, and
  the reason is true: the `403` comes only after the owner-scoped read, and the wire spec pins a stranger's `404`.
- **Specs:** 7 suites, 119 passed, 0 failed: `ExistenceNotLeakedRoutesSpec`, `WebhookIncrementalSwitchSpec` and its
  guard spec, the three HEL-2281 specs, and `DataSourceRepositorySpec`. No backend production file changed since the full
  suite of evaluation 2, in which only the test fixed here failed, so I did not run it again.
- `WebhookIncrementalSwitchSpec` now tests the real rename, and keeps the old case for a whole-row update.
- **My probes, repeated:** a multi-line list entry claimed by two new files now fails for one of them. Claimed once, and
  a file split in two, still pass. Six kinds of invisible note fail; Japanese text, and text after an invisible
  character, still pass.
- **Replay of the same 60 commits of main:** 142 findings, the same ones as recorded (55 label, 49 loop, 23 name, 15
  removal). Only the wording of the 15 removal messages differs. The stricter rule adds no false alarm there.
- Self-test 127 of 127. The check passes on this branch with the one note about the renamed repository test. Lint, format,
  parity and its self-test, hook scope, OpenSpec with `--strict`, spec structure, Scala quality, credential leak and
  repository integrity all exit 0.
- **Time against the 10 s limit:** 8.6 to 11.2 s over eight runs, two of them over 10 s, with other lanes running (load 7
  to 14 on 12 threads). Evaluation 2 measured 7.0 s, and the committed evidence says 5.6 to 6.3 s at load 5 to 6.
  About two thirds of the CPU time is system time, so it follows the machine's load. I count the limit as met on a machine
  that is not overloaded, but the margin is small. I have no CI measurement.

Issues: none that block.

### Phase 3: UI Review — N/A

No UI change. The token half of the HTTP probe stays parked, as evaluation 2 says. No server was started.

### Overall: PASS

### Non-blocking Suggestions

- Read the time of the two steps in the first CI run. If they are near 10 s, share repositories between self-test cases.
- One new false alarm, in a shape that the replay does not hold: a suite call moved line for line out of a file that also
  declares a `const` is now asked for a label. Before this commit it passed. One `describe` line answers it, and
  CONTRIBUTING.md says only that a moved file is "usually" left alone.
