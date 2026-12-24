## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: 768925e23b82981921f0334b73b6e3805a7cd4ba.

### Phase 1: Spec Review — PASS
All three change requests of evaluation-1 are resolved:
1. `probe-stats-and-stacks.txt` holds all 8 dumps with their `creating=` flags. Compared by script with
   `dump-cpu0.log`: every committed dump line occurs in the raw dump of the same number, except the "threads shown / left
   out" notes. The file states what it still leaves out.
2. design.md now describes dumps 1-6, 7 and 8 separately. Checked on the raw log: no BLOCKED thread in any dump, no
   socket-read or `org.postgresql` frame, the DB worker WAITING in dumps 1-6, and RUNNABLE loading a class in dump 7. H4 and
   H5 are ruled out only "as far as 7 samples of one run can", with the sampling gap and unsampled Postgres processes
   stated. That strength fits the evidence.
3. "67-138 ms" matches `probe-timings.txt`. The 16 cold creates in `margins-cpu0.txt` equal the values I extracted from
   the raw logs in cycle 1 (2454-3360).

`omission-check.txt`, sampled against the raw logs: priming maximum 2272 ms, setup GETs n=37 maximum 571 ms, GC pause maximum
293.855 ms (split-cpu0-06), pilot cold create 4193 ms, the timing-table ranges, and the byte comparisons I had made
myself in cycle 1 (red run and both raise-removed mutations). All agree.

### Phase 2: Code Review — PASS
- The only backend change since c657afb91 is a class doc comment, confirmed from the diff. It also fixes my cycle 1 wording
  suggestion. The branch still touches only the spec and its harness under `backend/`.
- My run at this head: spec 4/4. `check:scala-quality`, `check:openspec`, `check:no-credential-leak`, `format:check` exit 0.
- My cycle 1 results still apply (3/3 green under the red reproduction; raise-removed mutation red on the converse), since no code changed.
- Full suite: I did not run it. The executor's four `testfull-shard*.log` files show 0 failures; they date from
  14:10-14:31, before the rescale, so they cover the harness change but not the final spec values.

### Phase 3: UI Review — N/A

### Overall: PASS

### Non-blocking Suggestions
- design.md, "Not in that table": "so is one first pilot at `0-3`" reads as if that pilot were included. Say "nor is".
