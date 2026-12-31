# HEL-2310: Phone held sideways: Discard and Save & run partly behind the navigation, almost no pipeline list left

## Description

On a phone held sideways, the run buttons on the pipeline page are fully visible and the step list stays usable.

**Why:** `measured` in HEL-2308, at 667x375 with an unsaved draft and the "This pipeline changed" notice:

* The lowest 8 px of "Discard" and "Save & run" lie behind the navigation, so a tap there can hit a tab instead.
* Only 24 px of the step list is left, so no "Read a sample" button is fully visible.

**Done when**

* At 667x375 with a draft and the notice, no part of the run buttons is behind the navigation. (fails today)
* At least one whole step row, or a whole "Read a sample" button, can be scrolled into view. (fails today)
* One test fails if the buttons and the navigation overlap again.

**Must not**

* Change how upright phones look.
* Rebuild the run buttons. Owner decision, 2026-12-28: they stay as HEL-2308 built them (the list ends above them), and this case gets a small fix.

**Decide:** none
**Surfaces:** none

## Acceptance criteria

The "Done when" and "Must not" lists above are the acceptance criteria.

## From the driver (not in the ticket)

- Also look at 844x390 and at a sideways phone without the notice: the fix must not make them worse.
- Hiding, moving or rewording a control or the notice is a question for the owner.
- One browser test is allowed, one theme and one size, in an existing spec if one fits. Under 45 s of browser time.
