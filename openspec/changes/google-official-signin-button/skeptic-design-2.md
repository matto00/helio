## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### Verdict: BLOCKER

Parked on a permission refusal. This is not a judgment on the design: no CONFIRM and no REFUTE.

### What happened
- One compound Bash command was refused by the auto-mode check ("Unauthorized Access"). Nothing in it ran.
- The fault was the skeptic's. The command included `grep -rnil "google" frontend/src e2e scripts ...`. The recursive scan of `scripts/` would have opened `scripts/concertino/.concertino.env`, which the driver brief forbids for any tool. The trailing `grep -v env` filtered output only and did not prevent the read. The refusal message does not name the triggering part; this is the likely one.
- The same command also held permitted reads: `skeptic-design-1.md`, `LoginPage.tsx`, `auth.css`, and a listing of the unpacked bundle.
- The brief says a refusal parks and is never retried in another shape, so none of it was re-run.

### What was read
- `p2161.txt`, `ticket.md`, `proposal.md`, `design.md`, `tasks.md` and the `google-signin-button` spec, at HEAD 5743ea1848e2ac52683f5492f1da7d14f9f601a8 (change directory untracked).

### What was NOT verified
- Round 1's three change requests and whether the revision resolves them (that report was not read).
- The current login, register and `auth.css` code, and the "no other screen offers Google sign-in" claim.
- The bundle: PNG hashes, 160x160 size, logo position at (10,10), fill equal to the button fill.
- The guideline quotes, font source, axis range and text width.
- The token guards and the HEL-1859 policy text.

### To unblock
Spawn a fresh design-gate skeptic. Its searches should name `frontend/src` and `e2e` only, never `scripts/` or the repo root.
