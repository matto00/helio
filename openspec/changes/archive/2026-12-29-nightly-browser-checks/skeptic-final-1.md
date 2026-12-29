## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit cfda2c03213d0881d8ec98b753fdc59655729d77 against live base 8df6157373df95fc73d27b2be2c6d0ee8d440e57.

### What I verified (with evidence)

My probes use the change's own fake GitHub and fake Linear. Files, in `/home/matt/Development/helio/.concertino/runs/HEL-2306/evidence/`: `skeptic-final-probe.mjs`, `skeptic-final-probe.txt`, `skeptic-final-trial-fix.mjs`, `skeptic-final-probe-with-fix.txt`.

**Holds**

- **Skipped or red night as green.** The result is one job's conclusion for the exact commit. Skipped, cancelled, missing and still-running all count as "not green". A failed `decide` runs the tests. A leg stopped by its time limit makes `nightly-result` red.
- **Release check.** I ran it for this commit from `frontend/`: refused, exit 1. Blank override: refused. Outside a repository (a failed `git` read): refused. The recorded `DRY_RUN=1` run on real `main` passes as "older than this check".
- **Key.** One step of one job, limited by ref and event, with `scripts/nightly` only on disk. Fake Linear replies that echo the key in a message, a reply body or a data field did not print it. It printed only when I put it in the error-code field; that field accepts letters and underscores only, up to 40 characters, and the fake key happens to fit.
- **Untrusted text.** The only expressions in `run:` lines are the shard numbers. Names travel in files, are cut and cleaned, and sit in code spans. The repair ticket's title is not in a code span, but it is cleaned.
- **Counting.** Forks are left out, each run counts once, and an unreadable annotation fails loudly and names the run and job. On real run 52413974084 the first attempt's failed leg has the name the code matches.
- **Pull requests unchanged.** I listed the tests myself: 1769, the same files and titles as `main`. The nightly list is 251. No `removed-tests.json` is needed. The number of assertions per changed `e2e/` file is the same as on the base, so nothing was dropped inside the re-indented tests.
- **Gates.** I read the `selftest:nightly` log for 06b8fc203 (99 of 99) and its mutation log (68 of 68 red); the record file shows `lint` and `format:check` exit 0 on the same code. Only a report was added after it. `actionlint` on `e2e-slow.yml`: clean, run by me.
- **UI.** No product UI file changed.
- **Open by plan, not counted:** task 5.4, and the proof that the job token reads annotations. Both must be done before the merge.

**Does not hold**

- **A red night can end without anybody being told.** See change request 1.

### Verdict: REFUTE

One blocking finding, small. Everything else is sound.

### Change Requests

1. **BLOCKING. A red night is dropped when any red run of the same UTC day was already filed, even for another commit, other tests, and a ticket that is closed.** `scripts/nightly/tickets.mjs`, `reportRed`: `const held = await linear.holding(mark); if (held.length) return ...`, where `mark` is only the UTC date.

   Reproduced through `gatherRed` and the real ticket step:

   | Time (UTC) | Event | Result |
   | --- | --- | --- |
   | 01:00 | Manual run before a release, commit A, test A fails | HEL-900 created |
   | 04:00 | Fixed, HEL-900 closed | |
   | 09:40 | Scheduled night, commit B, test B fails | "helio-night-2026-12-29 is already recorded in HEL-900". No ticket, no comment, job green |
   | next night, `main` unmoved | Skipped night re-reads the red run | the same line again |

   Test B's name never reaches Linear. With HEL-900 still open the outcome is the same: no comment, and the ticket names only test A.

   This is not a rare clash. The release check asks for a manual run, 16:00 to 01:00 Pacific falls on the same UTC day as the next scheduled night, and that night usually starts around 09:00-10:00 UTC. It breaks the ticket's main line ("a red night opens a ticket by itself, or adds to the open one") and the spec's own scenario "a nightly run fails and no nightly ticket is open: one ticket is created". The docs sentence that describes it ("adds nothing, even if that ticket was already closed") does not settle it.

   The date mark was meant to stop the same run from being filed twice. The run link does that exactly. Smallest fix, in `reportRed`:

   ```js
   const [same] = await linear.holding(red.runUrl);
   if (same) return log(`this run is already recorded in ${same.identifier}`);
   // A second red run of a day adds nothing to a ticket that already has that day's comment.
   const told = (await linear.holding(mark)).find((t) => isOpen(t) && !hasLine(t, mark));
   if (told) return log(`${mark} is already recorded in ${told.identifier}`);
   ```

   Also pass `red.runUrl` instead of `mark` as the last argument of `create` and `addComment` there, so a lost answer is looked up by the run and not by an older text of the same day.

   I tried this on a scratch copy with the same probe. The closed case opens HEL-901, the open case adds one comment, and the later skipped night adds nothing. I did not run the full selftest on it.

   With it:
   - selftest cases for both rows (closed ticket, open ticket), red first. The existing case "the same night ... adds nothing, even closed" must hold the run link instead of only the date;
   - correct the sentence in `docs/nightly-browser-checks.md` ("A second red run on the same UTC day adds nothing...") and its "Planting a failure" step 2 ("the same day adds nothing"), the "Red night" paragraph of design D7, and the spec scenario "Same night twice" ("for the same run").

### Non-blocking notes

- **A deleted repair ticket still counts as open.** `isOpen` looks only at the state. Linear keeps a deleted ticket for a while with its old state and an archive date, and `holding` includes archived tickets. The probe shows "HEL-900 is open", so no repair ticket until it is purged. Smallest fix: `!t.archivedAt &&` in `isOpen` (included in the trial). Worth taking in the same edit.
- **One unreadable annotation stops repair tickets for up to 14 days.** `gather` then fails every night with the run's name. That is the spec's choice and it is loud. The way out is not written down; one docs sentence would do.
- **The refused key is noticed only on a night with something to report** (also in evaluation 1). After the merge, the planted failure is the first real use of the key, so do that check soon.
- **Read in the pull request's own run before the merge:** `access: token` in both `gather` lines with annotation reads above 0, and the leg times. `HOW_LONG` in `require-nightly.mjs` ("about 30 minutes") should then be set from the measurement together with the docs.
