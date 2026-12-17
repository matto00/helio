# HEL-2172: A dashboard opened earlier shows an Output's old settings when you return to it

## Description

**Correction, 2026-12-17:** opening the dashboard from inside the app also shows the old settings. A later review
of HEL-2043 found this in every run, for metrics and charts, including after an ordinary Output save. The text
below says the in-app case is correct; that is wrong. The likely cause is that the stored browser copy puts the
old settings back (`warmRestore.ts`, `seedOutputMeta`).

The browser keeps a stored copy of dashboards you opened recently. Saving an Output does not update or drop the
copies of other dashboards that show it. Loading one of those dashboards by its address then shows the Output's
old settings, and a reload does not fix it.

## Steps

1. Open dashboard A, which shows an Output. Then open dashboard B and wait a few seconds.
2. Change that Output, for example its chart note, with an ordinary Output save.
3. Load dashboard A's address in the browser.

## What happens

Dashboard A shows the old note. It still shows the old note after a reload. Opening A from inside the app is
correct (per the correction above: it is not; it is also stale).

## Expected

Dashboard A shows the saved settings after any page load.

## Acceptance criteria

- The steps above show the new settings on the first load.
- The same holds when another tab, another person or an agent changed the Output.
- A dashboard whose Outputs did not change still opens from its stored copy.
- A test fails without the fix.

## Agent notes

- Found while evaluating HEL-2043 (evaluation-8, "Also on main, not this ticket"). The evaluator reproduced it
  with main's own apply service and with an ordinary Output save.
- Checked on main at 1d61c7815: `OWN_WRITE_SOURCES` in
  `frontend/src/features/dashboards/tabs/warm/warmListeners.ts` has no entry for an Output update. Only Output,
  pipeline and source deletes drop stored copies. Re-confirmed on 2a037e2bb (premise-validation.md).
- Reproduce it first on current main (HEL-2043 merged as 7107956d3), both by address-bar load and by in-app open.
