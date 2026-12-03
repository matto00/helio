## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: f9d2910c154b53300c852059f862b0389103c1b1 (base 176c5473eb020489403c0a37bbe6f533e0e49362, resolved live)

### Phase 1: Spec Review — FAIL

Checklist:
- Five rules stated faithfully in CONTRIBUTING.md `## Follow-ups` (CONTRIBUTING.md:343-361). The only additions beyond the ticket text are the ones design.md sanctions: "round" = one executor fix plus evaluator re-check (Decision 2), the Follow-up label + `relatedTo` link (Decision 2), source-file-only scope, and the "grown over-limit file is split in the PR" clause (Decision 4), plus the Readiness project name (Decisions 5 and 8). No invented rules. PASS
- Pointers: CLAUDE.md:310-314 (titles only, names "Helio — Platform Readiness"), PR template, both `.cursor` files, linear-create-ticket.md. PASS, but see CR1 for the duplicate ladder.
- Evidence: I re-ran the grep-after pattern over the same file set. It returns the same 30 file:line hits as `evidence/grep-after.txt`; only the order differs. A wider grep of the other tracked `*.md`/`*.mdc` outside openspec found no other agent-instruction doc with follow-up policy text (docs/*, DESIGN.md, helio-mcp/README.md only mention historical follow-ups or "stale" in unrelated senses). reconciliation.txt classifies every hit. PASS
- pr-notes.md has (a) the upstream Concertino proposal for the orchestrator "Triaging a suggested follow-up" step, (b) the 14-day stale-close options with trade-offs and a recommendation, and says nothing is wired, (c) the Readiness name's source, a driver-relayed owner ruling of 2026-12-02. Nothing in the diff mutates Linear. PASS
- The file-length cleanup epic's id has 0 hits in `git diff BASE...HEAD`, in `git log --format=%B BASE..HEAD` and in pr-notes.md (grep counts 0/0/0). The rest of the change dir also has 0 hits. PASS
- Task 4.1 is orchestrator-owned and left unchecked, which is correct. Tasks 1.1-3.3 match the diff. PASS
- No scope creep; rendered Concertino files untouched. PASS
- workflow-state.md CONSTRAINTS: [] (nothing to honor). PASS
- **No repo doc contradicts the rules: FAIL (two internal inconsistencies, CR1 and CR2).**

Issues:
1. **"Stated only here" is false (drift risk).** CONTRIBUTING.md:346 says the five rules "are binding for every agent and are stated only here". But `.claude/commands/linear-create-ticket.md:127` restates rule 3 (the placement ladder) in full, including the Readiness clause. The two copies have already diverged: the CONTRIBUTING copy says "plain backlog with no project, skimmed weekly"; the command says "no project (plain backlog)" with no weekly skim. Decision 1 rejected a second copy of the policy for exactly this reason. The executor followed task 2.4 in good faith, but the result contradicts CONTRIBUTING's own claim.
2. **CONTRIBUTING.md:24 contradicts rule 1 on grown over-limit files.** Line 24 says: "A change that pushes a source file past ~400 lines splits it in the same PR …; files already over the limit are the file-length cleanup epic's backlog". That hands every already-over file to the epic. Rule 1 (CONTRIBUTING.md:350-351, Decision 4) says "A file already over the limit that the PR does not grow is the epic's. One the PR grows is split in the PR." An agent reading only the General section would leave a grown 600-line file for the epic, which is the outcome the owner's "fix in the causing PR" rule forbids.

### Phase 2: Code Review — PASS

Gates (my own run):
- No path matches `frontend/**` or `backend/**`, so the frontend/backend gate sets are not triggered.
- Prettier covers Markdown. I ran `prettier . --check` from the worktree root (the root `format:check` command), using the main checkout's prettier binary because the worktree has no root node_modules: "All matched files use Prettier code style!", exit 0.
- `node scripts/check-openspec-hygiene.mjs`: "openspec/ is clean", exit 0.
- Line counts: CONTRIBUTING.md is 387 lines (under 400), CLAUDE.md 331. No file-length finding.

Issues: none blocking. Prose is clear, there is no dead text, and the PR template and SKILL.md edits are minimal.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes. No servers started.

### Overall: FAIL

### Change Requests

1. Resolve the second copy of the placement ladder (CONTRIBUTING.md:346 vs `.claude/commands/linear-create-ticket.md:127`). Preferred fix: replace the ladder text in linear-create-ticket.md:127 with a pointer, for example: "a **follow-up** is placed by the placement ladder, `CONTRIBUTING.md` `## Follow-ups` rule 3 (read it before choosing; Readiness and security follow-ups go in "Helio — Platform Readiness"). Original work is assigned by description area:". Keep the checklist line at :157 as it is. If the command must keep the ladder inline, then reword CONTRIBUTING.md:346 so it no longer says "stated only here" (for example "this is the authoritative statement; other docs point here"), and make the command's copy match rule 3 word for word, including "skimmed weekly". Either option is acceptable, as long as no doc makes a false claim and no two copies differ.
2. CONTRIBUTING.md:24: qualify the epic clause to match rule 1. For example: "…splits it in the same PR, as does a change that grows a source file already over the limit (see **Follow-ups**, rule 1); over-limit files a PR does not grow are the file-length cleanup epic's backlog". Never write the epic's id.
3. Re-run the evidence grep and update `evidence/grep-after.txt` and `evidence/reconciliation.txt` to reflect the edited line(s).

### Non-blocking Suggestions

- `.cursor/rules/agent-workflow.mdc:53`: the pointer sits at the end of "## Testing Rules". It would read more naturally under "## Workflow Rules" (line 20). This does not affect correctness.
- `evidence/grep-after.txt` is not in the same file order as a plain re-run of the grep (CLAUDE.md first versus `git ls-files` order). The content is identical, so this is cosmetic.
