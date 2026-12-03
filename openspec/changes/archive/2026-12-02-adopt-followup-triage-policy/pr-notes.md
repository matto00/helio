# PR notes (HEL-1955)

## (a) Proposed upstream Concertino change (not edited here)

Target: Concertino repo, `core/roles/orchestrator.md`, section "Triaging a suggested follow-up" (rendered into
helio's gitignored `.claude/agents/concertino-orchestrator.md`; never hand-edit it). Exact text to add:

- Step 2 (sizing), append: "`effort=small` means the work fits in 1-2 execution/evaluation rounds; `effort=large`
  means more than 2."
- Step 5 `standalone`, append: "Set `project` by the consuming repo's placement ladder when it declares one (a
  `followUpPolicy` doc path in config), else leave it unset."
- New note at the end of the section: "Lint errors, scan findings and file-length issues are never triaged as
  follow-ups; they are fixed in the run."

The orchestrator raises this to the driver as a follow-up triage escalation (task 4.1). A `concertino sync` is not
needed for this PR's docs: every file changed here is tracked and hand-written, none is a rendered file.

## (b) Proposed 14-day stale-close mechanism (nothing wired)

"Untouched" = an open issue labelled `Follow-up` whose Linear `updatedAt` is older than 14 days; close with one line,
e.g. "Closed: untouched 14 days under the follow-up policy; reopen if still needed."

- (a) Concertino driver step (sweep at each dispatch): runs where the queue is already read; only runs while a driver
  runs, and needs an upstream Concertino change.
- (b) GitHub Actions scheduled job: unattended and auditable, but needs a new Linear API key secret, a write-capable
  credential in CI and a workflow that mutates Linear (forbidden by this ticket).
- (c) Repo script (`list` default, `--close` opt-in) run by the driver at the weekly backlog skim: cheapest, human in
  the loop, but depends on someone running it.

Recommendation: (c) first, promoted to (b) only if skims get skipped. Caveat: any automated edit (label sync, bot
comment) bumps `updatedAt`, so a script should prefer the newest human comment or state change where the API exposes it.
No script is built here.

## (c) Readiness project name source

"Helio — Platform Readiness" (formerly "Helio v0.12 — Readiness") is a driver-relayed owner ruling of 2026-12-02
(design.md Decision 8). The live ticket still says to pick a name and confirm; the Linear rename was done by the
driver. This change only uses the name in docs.
