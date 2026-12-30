## Context

Facts, each measured for this ticket:

- `actions/checkout@v7` (commit 3d3c42e5) wraps `git fetch` in `retryHelper.execute`: 3 attempts in total, 10 to 20 s
  apart (`src/retry-helper.ts`). It copies `process.env` into git's environment (`execGit`). It has no time limit:
  upstream issue 631 and pull request 2390 are open.
- The hung jobs: `frontend-jest (3)` sat in one single fetch for 9 min 58 s; `e2e-prod-build` ran into its 8 min limit;
  `security` into its 5 min limit. The orphans were `git`, `git`, `git-remote-https` and no pack process, so the server
  had not answered. No attempt had ended, so curl's 300 s connect limit was not what they were waiting for (this
  cannot be told for `security`).
- `GIT_HTTP_LOW_SPEED_LIMIT` / `GIT_HTTP_LOW_SPEED_TIME` make git end such a transfer. `scripts/release/cut-release.sh`
  and `audit-releases.sh` already use them (1024 / 30) for the same fault.
- The real, unmodified action against a local stalling server (`evidence/real-action-stall-runs.txt`):

| Server | Setting | Result |
| --- | --- | --- |
| healthy | none / 20 s | 0.3 s / 0.2 s |
| silent once | none | still hanging at 60 s (red) |
| silent once, before the answer / on the request / mid-pack | 20 s | second try succeeds, 35.3 / 35.3 / 45.4 s |
| always silent | 20 s | job step fails in 96.2 s |
| refuses the connection | 20 s | job step fails in 32.1 s |

- git 2.43.0 with curl 8.5.0 on ubuntu 24.04 behaves the same (20 to 22 s; `evidence/ubuntu-24.04-git-2.43-curl-8.5.txt`).
- 351 successful checkout steps of 13 recent runs: median 11 s, p99 16 s, max 24 s, all of it, setup included
  (`evidence/checkout-step-seconds.txt`).

## Goals / Non-Goals

**Goals:** a stalled checkout costs about a minute at most when the retry works, and under 3 minutes when every try
stalls; no job can be added without the limit.

**Non-Goals:** see the proposal.

## Decisions

**D1. A workflow-level `env:` in both files, no wrapper.**

```yaml
env:
  GIT_HTTP_LOW_SPEED_LIMIT: 1000
  GIT_HTTP_LOW_SPEED_TIME: 20
```

Workflow env exists before the first step, so there is no "a local action needs a checkout first" problem, and it is
one setting per file instead of a copy per job. The driver accepted this reading of "one shared step" on the ticket.
Rejected: a composite action fetched by commit from our own repository around `actions/checkout` (own kill-and-retry
code, own cleanup of a half-written `.git`); a step `timeout-minutes` (stops, never retries, a copy per job).

**D2. 20 seconds below 1,000 bytes per second.** The whole step took at most 24 s in 351 checkouts, most of it not silent,
so 20 s of near silence is not normal; if it happens, it costs one retry, not the job. The limit is above git's
keep-alive traffic (about 1 byte/s while a server prepares a pack), so a server that is stuck there also counts.
20 rather than 30: the `reuse` job gives its checkout 1 minute, and 20 + (10 to 20) + about 11 s fits; the worst case of
three stalls, about 3 x 26 + 2 x 20 = 118 s, fits the shortest job limit (5 min).

**D3. What else the setting reaches: nothing today.** It applies to every git command over HTTP in the two workflows.
A search of both files, `.github/actions/e2e-setup` and the scripts they run found no other: npm lock files hold no git
dependency, sbt has none, the remaining `git clone`/`git fetch` calls in self-tests use `file://` or a path (not HTTP),
and the image build runs in the docker daemon, which does not get the job's environment. If a later step fetches over
HTTP, 20 s of near silence is a fault for it too, but it has no retry unless it brings one.

**D4. A clean second try.** git ends itself (exit 128), it is not killed, so it removes its own lock and temporary pack
files, and the action's own retry runs in the same directory. The mid-pack case above shows it.

**D5. Failure text.** The log shows git's reason (`Operation too slow. Less than 1000 bytes/sec transferred the last 20
seconds`, or `Failed to connect`), `Waiting N seconds before trying again`, and at the end
`##[error]The process '/usr/bin/git' failed with exit code 128`.

**D6. Guard `scripts/check-ci-checkout-stall.mjs`** (parses both files with js-yaml, fails closed):
- the workflow `env` has both keys as whole numbers: limit at least 100 (well above git's keep-alive traffic of about
  1 byte/s, see D2), time from 10 to 60;
- nothing under `jobs` mentions `GIT_HTTP_LOW_SPEED` (a job, step or run line would override it);
- each file has at least one `actions/checkout@` step, and none uses `ssh-key` (the limit is for HTTP only);
- no job is a reusable-workflow call (`jobs.<id>.uses`), which does not receive the caller's `env`.

**D7. Self-test `scripts/check-ci-checkout-stall.selftest.mjs`.** Each rule is broken once in a parsed copy and must be
reported. One live case: a loopback server on port 0 that accepts a request and never answers, and the runner's own git
with each workflow file's `env` as parsed (the time value is replaced by 1 s only where the file has that exact key; a
missing or misspelled key is never added, so it goes red). It passes on
what git says (non-zero exit and `Operation too slow`), never on how long it took. The only clock is a 120 s cap that
kills a git that never gives up, which is the failure. A slow machine makes it later, not red. The child gets a clean
environment without inherited `GIT_*` variables, an empty HOME and no proxy.

**D8. CI only.** One npm script runs guard and self-test in the `frontend` job, like the neighbouring self-tests. No
`.husky/**` change. (`frontend` skips on a main push that reuses a green pull-request run of the same tree, which is fine.)

## Risks / Trade-offs

- A hang while connecting or in the TLS handshake lasts curl's fixed 300 s (measured 300.1 s), then the action retries.
  git has no setting for it. Such a hang still uses up a job with a 5-minute limit. Accepted by the driver on the ticket.
- The nightly `tickets` job uses a sparse checkout: its files come in a second request that the action does not retry. A
  hang there is stopped after 20 s and fails that job. Accepted by the driver on the ticket.
- The action's one REST call before the fetch (repository object format) is not git and is not covered; none of the
  hangs was there.
- The runner is only seen after the push; the live self-test case is what shows it.
- `ci.yml` is far over the 400-line guideline and grows by a few lines. GitHub needs one file per workflow; the ticket
  names this file, and the lines are the change.

## Test decision

The fault is wiring and git behaviour, so the cheapest level is a node self-test, which is what the repository uses for
its workflows. No browser, jest or backend test. The stall runs of the full action stay as evidence, not as a test.
