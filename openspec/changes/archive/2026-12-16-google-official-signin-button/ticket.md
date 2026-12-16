# HEL-2161: Use Google's official sign-in button on the login and register pages

## Description

The "Continue with Google" button on the login and register pages shows a plain letter "G" in Helio's generic secondary button. Google's Sign in with Google branding guidelines require its official multicolour logo and an approved button style. Brand verification of the consent screen can be refused without it, so this should be live before the owner submits.

## Acceptance criteria

- The login and register buttons follow Google's current Sign in with Google branding guidelines (https://developers.google.com/identity/branding-guidelines): the official logo unmodified, an approved light, dark or neutral style, and approved wording. The design records the guideline text it relied on and the date it was read.
- Both buttons come from one shared component. The button is at least as prominent as the other sign-in options.
- The logo is served from Helio, not loaded from Google, so it works under the content security policy from HEL-1859.
- Today's behaviour is unchanged: the sign-in start request, the pending state, and the error message.
- Checked at 390 and 1280 px in light and dark.

## Agent notes

The buttons are in `LoginPage.tsx`, `RegisterPage.tsx` and `auth.css` (`.auth-google-btn`) under `frontend/src/features/auth/ui/`, using `useGoogleSignIn`. Console and consent-screen steps are out of scope.
