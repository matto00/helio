# HEL-2121: Dashboard meta row says "0 panels" when the panel list failed to load

## Description

Found while delivering HEL-2103 (pre-existing). When a dashboard's panel list request fails, the meta row still shows
"0 panels", which reads as an empty dashboard rather than a load failure.

## Acceptance criteria

- When the panel list fails, the meta row does not claim a panel count (it shows nothing, or a short failure state
  consistent with DESIGN.md's UI state patterns).
- A test makes the list request fail and proves the count is not shown (red on current code).

## Driver brief (claims to verify, not facts)

- Reproduce first: make the panel-list request fail and confirm "0 panels" shows.
- When the list failed, the meta row claims no count. The loading state and a real empty dashboard ("0 panels" is
  correct there) stay as they are: test all three states.
- Red first (count shown on failure on current code), committed before the fix, with a mutation proving the test can
  fail. Compare against the running app in both themes.
- Lane C runs HEL-2120 (gradient dashboard contrast) near the meta row: merge main before the final gate.
