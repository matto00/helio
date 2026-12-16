## Why

The Google button on `/login` and `/register` is a plain letter "G" in Helio's secondary button. Google's branding guidelines require the official multicolour logo and an approved style, and brand verification can be refused without them.

## What Changes

- One shared `GoogleSignInButton` replaces the duplicated markup on both pages. Wording stays "Continue with Google".
- The button uses Google's approved Light style in the light theme and Dark style in the dark theme, with the logo from Google's own asset bundle and the Google Sans Medium font.
- Logo and font are served by Helio. Nothing for this button loads from Google.
- `DESIGN.md` records that Google's rules win for this one button.
- No change to the sign-in request, fallback, pending state, errors or accessible name.

## Capabilities

### New Capabilities

- `google-signin-button`: the look, assets and behaviour of the shared Google sign-in button.

### Modified Capabilities

None. `frontend-auth-ui` keeps its "Continue with Google" requirement unchanged.

## Non-goals

- The Google Cloud console, the consent screen, or Google's own button script.
- Helio's other fonts (they keep loading as today).
- The MFA, password or consent-page buttons.

## Impact

Frontend only: `frontend/src/features/auth/ui/`, two logo PNGs and one small font file (about 25 KB in total, also added to the service-worker precache), token-guard pins, `DESIGN.md`, one e2e spec.
