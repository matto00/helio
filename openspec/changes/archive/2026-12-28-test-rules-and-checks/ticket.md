# HEL-2305: Write the test rules into CONTRIBUTING.md and check them in CI

## Description

Owner decisions, 2026-12-27 (plan: HEL-2304). `CONTRIBUTING.md` is the home of the rules, because every delivery agent must read it.

**The rules**

1. Use the cheapest test that can catch the fault. A new browser test carries a label that says why it needs a browser: flow, layout, colour, focus or browser.
2. One theme and one size, except for colour tests and width limits. The second theme and the extra sizes run nightly.
3. A ticket adds at most 45 seconds of browser test time, and a whole CI run stays under 350 runner minutes.
4. Extend an existing test before adding a file. Name browser files by feature, not by ticket.
5. A fix's proof becomes a permanent test only if the fault could come back.
6. Any ticket may remove a test if the PR names the test that still catches the fault and shows it failing on a deliberate fault. Tests for sign-in, permissions, row-level security, secrets, billing and data loss need the owner's yes.

**Done when**

* The rules are in `CONTRIBUTING.md`, short, with an example for each. `DESIGN.md` and `MISTAKES.md` don't contradict them.
* The numbers (45 seconds, 350 minutes) are in one settings file that the checks read.
* CI fails on a new browser test without a label, a new file named after a ticket, a loop over themes or sizes without a reason, and a removed test without a named survivor. Existing files are left alone until a ticket touches them.
* Each check has a self-test. The checks together take less than 10 seconds.

Enforcing the two time limits is a separate ticket (HEL-2307).

origin_kind: followup
origin_ticket: HEL-2304

## Owner decisions and driver notes (2026-12-27)

- Owner, by form: ceiling "350 minutes"; per ticket "45 seconds"; wide sweeps "Nightly + releases"; removing tests
  "Any ticket, with limits": sign-in, permissions, row-level security, secrets, billing and data loss need the owner's yes.
- The rules text is the owner's: shorten and give examples, but don't change a number, add a rule or soften one.
- "New" is judged from the diff against main. The check must work in CI, on main without a PR, and locally. When the
  diff can't be read it fails with a clear message; it never passes silently.
- The survivor's name must be readable by a script, and a moved or renamed test must not raise a false alarm.
- The settings file holds only the numbers and lists used now (HEL-2306 and HEL-2307 read it later).
- 361 existing browser files stay as they are: no renames, no bulk labels, no e2e spec edits in this ticket.
- Test the check against the diffs of the lanes in flight (HEL-2299, HEL-542, HEL-2288) and report what it flags.
- Node only, no product code, no browser run, no migration.
- Driver, on a removed feature or a reverted change (no test can survive): the owner decides later. Build the strict
  reading. The failure message says: if the behaviour itself was removed or reverted, ask the owner; don't name a
  survivor that isn't one. A second kind of line must be a small addition later, but is neither built nor mentioned in
  the rules. **Superseded** by the owner decision below.
- Owner, by form, relayed by the driver (2026-12-27), on a feature that is deleted or a change that is reverted:
  "Allow a note (Recommended)". The option read: "The PR says "behaviour removed: <what>" and the reviewers check that
  it's true. Tests for sign-in, permissions, row-level security, secrets, billing and data loss still need your yes."
