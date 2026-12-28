## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: fd41eac8e40b4d5f2a65cfdbe7dc882281600a99

### Phase 1: Spec Review — PASS

Issues: none. The change request of evaluation-2 is resolved.

- **Condition 3** now adds the mean saving back to every group, in measurements.md and in `measure.mjs`. In
  `control-no-restore.txt` the 13 runs that lost time all give a longer run (+1 to +12 s) and so fail it. The two that gained time by
  chance (52326580881, 52368388159) give a shorter one. The even-spread figures match my own separate calculation in evaluation-2
  for all 12 runs it covered.
- I ran the tool myself on five runs, and each result equals its line in the control file. 52354010874 now stops with
  "no verdict: no healthy line for e2e15" and exit 1, where it used to loop.
- Condition 2's noise range (-3.4 to +2.5 runner minutes) is written beside the 5-minute limit, and so is the caution about the 19 s.
- `evidence/measure.mjs` is identical to the scratch tool.
- The "Done when" table of evaluation-2 still holds: the 5-minute saving, the whole run and the restore on the real runner are
  settled only by the pull request's CI run, as is HEL-2314's `security` job.

### Phase 2: Code Review — PASS

Issues: none.

- Only four files under this change folder differ from 169e5ccec, so evaluation-2's code findings stand.
- `gate-run.sh check` answers REUSE for lint, format:check and check:openspec. Its key leaves out `openspec/changes/`, so I checked the new
  files separately: ESLint and Prettier both ignore `openspec/`, and a fresh check:openspec, check:test-rules,
  check:repo-integrity, check:no-credential-leak and check:e2e-evidence-paths all pass.

### Phase 3: UI Review — N/A

### Overall: PASS

### Non-blocking Suggestions

- With the mean added back, condition 3 nearly always follows the sign of condition 2, so it adds little beyond it. That makes the raw
  run time, queued time and longest group, which measurements.md already promises to write down, the only independent view of the whole run.
- The tool counts only the groups whose log was fetched. Compare its "groups" figure with the run's browser jobs, as condition 1's "every group" needs.
