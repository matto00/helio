# Red runs and mutations

Every `.txt` here is written by ScalaTest's own file reporter (`testOnly ... -- -fW <file>`).

- `backend-red.txt`: the specs of section 3 against the code before any implementation (38 failed, 9 passed; the 9 assert what
  already held). Specs that inject the cap or use a new hook could not compile then; the mutations below show they can fail.

| File                                       | Mutation applied to the finished code, then reverted                             |
| ------------------------------------------ | -------------------------------------------------------------------------------- |
| `mutation-1-no-trim.txt`                   | the append no longer trims                                                       |
| `mutation-2-skipped-rows-ignored.txt`      | the reader no longer drops `skipped_rows` leading rows                           |
| `mutation-3-read-ignores-stored-shape.txt` | the reader classifies for itself instead of using the stored shape               |
| `mutation-4-no-path-recheck-under-lock.txt` | the write compares only the mode under the lock, not the paths                  |
| `mutation-5-untyped-forgotten.txt`         | the merge is given no untyped names for the delivery                             |
| `mutation-6-dropped-count-not-kept.txt`    | the state row's dropped count is never added to                                  |
| `mutation-7-rename-writes-config.txt`      | a rename writes back the config it read earlier                                  |
| `mutation-8-no-switch-recheck.txt`         | the switch's write no longer compares the source with what it priced             |
| `mutation-9-client-cap-changed.txt`        | only the client's row cap is changed (Jest `--json` output)                      |

Red runs of the review fixes (evaluation 1), each against the code before its fix: `review-1-backend-red.txt` (same-hash path
names; a rename undone by a switch) and `review-2-frontend-red.txt` (the switch decided on the page-load row count; Jest `--json`
output). The red run of the first implementation did not cover the switch's recheck; `mutation-8` does.

Red runs of the final review's fixes (`skeptic-final-1.md`), each against the code before its fix: `review-3-backend-red.txt` (the
sample of a source that dropped older rows, and the draft preview of a join on it) and `review-4-frontend-red.txt` (the partial
mark's wording and the "Checking…" button; Jest `--json` output).
