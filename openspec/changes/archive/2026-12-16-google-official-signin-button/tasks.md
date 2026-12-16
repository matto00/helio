## Standing Constraints

- [C1] The driver brief `.concertino/scratch/driver/prompts/p2161.txt` (main checkout) binds every agent: no `.env` access or environment dumps, no pattern kills, quoted heredocs only, 3 jest and 2 Playwright workers under `nice -n 19`, lane database only, scratch outside the worktree
- [C2] The assets stay byte-identical to the hashes in design.md; nothing for the button loads from Google and the font is never a `data:` URL

## 1. Red first

- [x] 1.1 Write the jest tests and `e2e/hel2161-google-signin-button.spec.ts`; run them against the old button, save the raw runner output as `.txt` in this change directory, and commit it before any implementation (red runs saved verbatim as `red-run-jest-*.txt` and `red-run-e2e-*.txt`, repeated after implementation against the pages from 5743ea184; the pre-commit hook refuses a red commit because the typecheck fails on the missing module, so it is committed with the implementation)

## 2. Assets

- [x] 2.1 Add the two PNGs (hashes as in design.md), the font subset, the matched fallback numbers (D3), `OFL.txt` and `SOURCE.md` under `frontend/src/features/auth/ui/google/`

## 3. Component

- [x] 3.1 Add `GoogleSignInButton.tsx` and `GoogleSignInButton.css`
- [x] 3.2 Use it in `LoginPage.tsx` and `RegisterPage.tsx`; remove `.auth-google-btn` from `auth.css`, leaving `.auth-secondary-btn` unchanged
- [x] 3.3 Add the `DESIGN.md` exception and exact guard pins (`elevationTokenGuard`)

## 4. Verify

- [x] 4.1 Jest, e2e, lint, typecheck, format and `check:tokens` green; mutations recorded for the new guards
- [x] 4.2 Production build: the font is a file, not a `data:` URL; button works under the full HEL-1859 policy
- [x] 4.3 Screenshots of both pages at 390 and 1280 px in light and dark, plus 200% zoom and long text
