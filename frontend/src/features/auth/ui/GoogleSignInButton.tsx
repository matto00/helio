import "./GoogleSignInButton.css";
import type { useGoogleSignIn } from "./useGoogleSignIn";

/**
 * HEL-2161: the one Google sign-in button, shared by `LoginPage` and `RegisterPage`, styled to Google's branding
 * guidelines (see `GoogleSignInButton.css`). The page owns `useGoogleSignIn` (it needs `error`/`clearError` for the
 * HEL-837 429 message, rendered by `GoogleSignInError`), so it passes the hook's result in.
 * The logo is decoration (`aria-hidden`); the accessible name is the visible approved wording.
 */
export type GoogleSignIn = ReturnType<typeof useGoogleSignIn>;

export function GoogleSignInButton({
  google,
}: {
  google: Pick<GoogleSignIn, "pending" | "start">;
}) {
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

/** HEL-837: the server's 429 message for a rate-limited Google start; nothing when there is no error. */
export function GoogleSignInError({ error }: { error: string | null }) {
  if (!error) return null;
  return (
    <div role="alert" className="auth-error">
      {error}
    </div>
  );
}
