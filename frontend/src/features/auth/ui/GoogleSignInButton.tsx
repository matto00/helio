import "./GoogleSignInButton.css";
import { useGoogleSignIn } from "./useGoogleSignIn";

/**
 * HEL-2161: the one Google sign-in button, shared by `LoginPage` and `RegisterPage`, styled to Google's branding
 * guidelines (see `GoogleSignInButton.css`). It owns `useGoogleSignIn`, so a page passes only its `returnPath`.
 * The logo is decoration (`aria-hidden`); the accessible name is the visible approved wording.
 */
export function GoogleSignInButton({ returnPath }: { returnPath: string | null }) {
  const google = useGoogleSignIn(returnPath);
  return (
    <button
      type="button"
      className="google-signin-btn"
      onClick={google.start}
      disabled={google.pending}
    >
      <span className="google-signin-btn__logo" aria-hidden="true" />
      <span className="google-signin-btn__label">Continue with Google</span>
    </button>
  );
}
