# HEL-2063: Quick launcher at 390 px: the composer clips its Send button

## Description

On a 390 px phone, the quick launcher's composer cuts off its Send button. The HEL-2032 lane found this while checking
the Refine dialog at phone width (HEL-2032 skeptic-final-1.md, lines 98-99, screenshot
skeptic-beta-phone-launcher.png).

## Acceptance criteria

- [ ] At 390 px, the whole Send button is visible and tappable, in both themes.
- [ ] An e2e test at 390 px fails on today's main and passes with the fix.

## Driver brief (claims to verify, not facts)

- Reproduce in the running app at 390 px in both themes before changing anything; measure the Send button's box against
  the composer and its clip container; check 375 px and 768 px too.
- Fix per DESIGN.md (tokens, 44 px touch target), no one-off pixel values; do not break the composer at desktop widths.
- e2e at 390 px: red on today's main (committed as .txt), green with the fix, both themes, asserting the whole button is
  inside its visible container and clickable. Keep the spec fast.
- HEL-2049 removed the .env fallback from e2e/support/db.cjs: export DATABASE_URL (and DB_USER) for Playwright and
  cleanup. e2e has 14 legs since HEL-2093.
