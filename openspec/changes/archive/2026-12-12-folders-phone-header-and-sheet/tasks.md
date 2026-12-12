## Standing Constraints

## 1. Red evidence

- [x] 1.1 Running app, 390 px, both themes, /sources /pipelines /connectors: capture the folder menu's bounding box vs the viewport and scroll wrapper at both scroll ends, plus the dashboards/sources/pipelines sheets without folders; save screenshots and measurements as evidence
- [x] 1.2 Capture 1280 px fine-pointer screenshots of the three overview pages and the dashboards/sources/pipelines side lists in both themes, and the folder API requests made on /dashboards and /pipelines at 1280 px, before any change
- [x] 1.3 Write the failing e2e spec(s) and new jest test files, run them red, commit the red output as .txt

## 2. Frontend

- [x] 2.1 Pin the folder table header, the Unfiled header and the folder-level error row (D1); verify at both scroll ends at 390 px that they stay put and that no wrapper changed width
- [x] 2.2 Bring FolderHeader controls to the 44px touch floor under a coarse pointer (D3); verify computed targets at 390 px and at 1024 px coarse
- [x] 2.3 Extract the sheet item row into MobileNavSheetRow.tsx with unchanged DOM; verify the existing MobileNavSheet jest files still pass unchanged
- [x] 2.4 Add usePickerFolders with phone-only, current-kind fetch (D4); verify with jest mocking matchMedia for both cases
- [x] 2.5 Add MobileNavSheetFolderList and MobileNavSheetFolders.css: disclosure-only header, session-scoped reveal, footer once, EmptyState precedence, inline error (D4, D5, D6); verify in jest
- [x] 2.6 Wire the hook in MobileShell for dashboards, sources and pipelines; verify grantee scoping (D7)

## 3. Tests

- [x] 3.1 Jest (new files): grouped/flat sheet, Share/footer/EmptyState under a grouped model, toggle saves and keeps the sheet open, A→B reveal sequence, late-arriving folders, failed save error, grantee scoping, phone/desktop fetch, CSS locks for pinning and 44px rules; run green
- [x] 3.2 e2e at 390 px both themes: three overview tables pinned at both scroll ends, three sheets grouped; 1024 px coarse touch floor; 1280 px folder requests unchanged; run green with 2 Playwright workers
- [x] 3.3 Mutations, each must turn a named test red: remove the sticky rule; drop the 44px header rule; group by an unscoped folder list; use useFolderReveal's persistent set instead of the session set; fetch both kinds unconditionally; drop secondaryAction from the grouped branch; record results
- [x] 3.4 Capture 1280 px after screenshots in both themes and compare with 1.2; capture 390 px green evidence
- [x] 3.5 Run lint, typecheck, format check and the full frontend jest suite; all pass; no file over ~400 lines created or grown past it

## 4. Fold-ins (owner, 2026-12-12)

- [x] 4.1 Merge origin/main (HEL-2088, HEL-2083) into the branch and re-run the commit-hook gates; commit the merge
- [x] 4.2 Red first: new e2e test of the sources row actions at 390 px (both themes, coarse pointer: scroll to a row, Move to, options and cancel in view, ≥44px, file the source); run on the pre-fix code, commit the red output as .txt
- [x] 4.3 Red first (after confirming the sheet trigger is reachable on /pipelines/:id at 390 px): cold deep-link e2e at 390 px (sheet lists owned and shared pipelines) and at 1280 px (side list), each in a fresh page; probe and record the root cause at both widths (D10); commit the red output as .txt
- [x] 4.4 Pin the MovePicker row and the item move-error row with the exact D9 markup, and add the D11 coarse-pointer 44px rule for the pinned table picker; verify the sources, pipelines and connectors pickers are on screen at 390 px, unchanged at 1280 px (sources picker box top and height equal before and after at 1280 px fine pointer, Comfortable and Compact density); report the new HEL-2097 baseline in the hand-back
- [x] 4.5 Dispatch the current picker's collection fetch when idle (D10); jest for idle/loaded and per kind
- [x] 4.6 Mutations: drop the MovePicker pin; remove the D11 44px rule (incl. the "Q1" width assertion); drop the sources extra-pad variables; remove the deep-link dispatch; each must turn a named test red; record results
- [x] 4.7 Re-run gates, the HEL-2078 specs and the regression specs (hel1668-phone-sheet, hel2035, hel2077); no file past ~400 lines
