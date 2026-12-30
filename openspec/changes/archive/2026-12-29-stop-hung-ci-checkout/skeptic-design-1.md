## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
- **The action retries but has no time limit.** `up/retry-helper.ts`: 3 attempts, 10 to 20 s apart. `git.fetch` is wrapped in it, and `execGit` copies `process.env`. The dist used for the probes has the same sha256 (b604bf1c...) as `actions/checkout` tag v7 on GitHub, downloaded now.
- **The real hangs.** `logs/161923569263.txt`: one single fetch command from 18:01:45 to 18:11:44, cancelled, no "Waiting" line; that is past curl's 300 s connect limit, so it was connected and silent. `logs/162132707104.txt`: 296 s in one fetch, so its kind cannot be told, as the design says. Both left git, git, git-remote-https and no pack process. I had no log for the `e2e-prod-build` hang.
- **The fix, rerun by me.** Real v7 dist, server silent once, limit 1000/20: `rc=0 in 30.4 s`, "Operation too slow", "Waiting 10 seconds", second fetch succeeds. The stored red run (no setting) is still hanging at 60 s.
- **A gap in the design's proof, now closed.** Its server speaks plain HTTP/1.1 only; github.com speaks HTTP/2 over TLS. I ran git 2.98.0 against a local HTTP/2-only TLS server: silent before headers rc=128 at 20 s, silent after headers rc=128 at 20 s, both "Operation too slow". With time 1: rc=128 at 1 s, so the shortened self-test case works. Control without the setting: still hanging at 40 s (rc=124).
- **Numbers.** The duration table sums to 351, median 11, max 24. Three stalls of about 26 s plus two waits of at most 20 s is about 118 s, below the 5 min job limits. `reuse` has a 1 minute step limit with continue-on-error, so one stall and a retry fit.
- **Reach (D3).** `git grep` for git network commands: the only HTTP ones are the release scripts and `publish-helio-mcp.yml`, neither run by these two workflows. Self-test clones use `file://` or a path. No git dependency in the lock files. The release scripts keep an inherited value and are not run here.
- **Workflow shape.** Neither file has a workflow-level `env`, a container job, a reusable-workflow call, ssh-key, lfs or submodules. `nightly-result` has no checkout, which D6 allows (at least one checkout per file). js-yaml is a root devDependency, and CI-only self-tests in `frontend` are an existing pattern.
- **Acceptance criteria.** Stop and retry: D1/D2. Real failure is red with a reason: D5, stored runs `rc=1` with `##[error]`. Permissions and credentials: unchanged, C4. One shared setting and stated added time: D1 and the context table. The three deviations (one setting per file, connect hang, sparse second download) are recorded in ticket.md as driver rulings; I have no Linear access to check them there.
- **Placeholders, contradictions, scope.** None found. Tasks cover every decision; the spec delta matches D1, D2, D6 and D7.

### Stated selection criterion
"Workflow env exists before the first step, so there is no "a local action needs a checkout first" problem, and it is one setting per file instead of a copy per job."

### Verdict: CONFIRM

### Non-blocking notes
- Task 3.2: if the npm script chains guard and self-test with `&&`, a red guard hides the live case. Run the two files separately for the mutation evidence. With a removed or misspelled key the live case is red only after its 120 s cap; that is expected.
- D7 shortens "only the time": with a misspelled time key the self-test should pass the misspelled name through or report the missing key, not add the correct name itself, or the case would be green.
- The live case shows that the runner's git obeys the file's values. That the action hands them to git on the runner is shown only by the stored runs. After the push, the checkout step's log group (it lists `env:`) is the cheap confirmation.
- The "under 3 minutes" goal is for a stall after connecting. A connect hang (300 s) still uses up a 5 minute job; the risk section says 300 s, and one more clause naming the 5 minute jobs would make it complete.
- The HTTP/2 result above can be added to the design's evidence.
