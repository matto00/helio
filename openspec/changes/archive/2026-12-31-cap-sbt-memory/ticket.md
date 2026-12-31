# HEL-2337: Backend: the documented memory cap for sbt has no effect; set a real one and correct the docs

## Description

A plain `sbt` in `backend/` on a developer's computer has a memory cap that is set in the repo, and the docs say what is true.

**Why:** `measured` while running HEL-2326 (2026-12-29). The docs say to cap sbt with `SBT_OPTS=-J-Xmx3g`, but in `backend/` that setting is ignored. So sbt runs with its default, a quarter of the computer's memory (16 GB here), and several tickets at once can use far more than planned.

**Done when**
- A plain `sbt` in `backend/` has a cap that is set in the repo. The plan says which value, with a measurement of what the compile and the full suite need. (fails today)
- A one-off override works and is documented.
- The table in `CLAUDE.md`, "Local resource caps" in `CONTRIBUTING.md` and the note in `MISTAKES.md` say what is true.
- `WebhookSigningSecretBodySpec` no longer fails when the database is slow. A cut-off or garbled request then gets a closed connection and no 400, and for those three cases the test accepts that. (Owner, 2026-12-30: "Let the test accept it (Recommended)", in the same PR.)

**Must not**
- Change the values that CI and the Docker image build have today, unless the plan says why.
- Weaken the webhook test otherwise: it still checks that nothing is stored, repeated or logged, and that any answer that does come is a 400.
- Edit `CLAUDE.md` without the owner's yes in the driver session.

**Decide:** none
**Surfaces:** none

origin_kind: followup
origin_ticket: HEL-2326

Agent notes (as of a7b51de65, may be stale): `backend/.sbtopts` exists and wins over `SBT_OPTS`. `sbt -J-Xmx6g` and `JAVA_TOOL_OPTIONS=-Xmx6g` did work.

## Rulings after filing

- CLAUDE.md (owner, 2026-12-31, by form in the driver session, option "HEL-2337: CLAUDE.md lines"): "Correct only the lines about sbt's memory cap, so
  they say what is true after the change." Nothing else in that file may change.
- The webhook test (owner, 2026-12-30): the yes covers exactly the three cases, a declared body cut off, a chunked body cut off, a chunked body badly
  framed. Every other case keeps its present expectation.
- Open question for the owner, parked 2026-12-31 (found by the design review): a fourth case of the same spec, "5,000 chunked bytes", also gets a
  closed connection and no answer when the database is slow. That request is complete and well framed, only too long. May the test accept the close
  there too? Until the owner answers, that case stays strict, so the spec can still fail there on a slow database.
