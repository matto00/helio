/** HEL-1856: the coded auth refusals the backend answers (`schemas/auth/auth-error-response.schema.json`) and the message the
 *  web client shows for each. The copy is pinned equal to the server's own messages by the seam tests that read
 *  `shared-test-fixtures/auth-errors`. */

/** Codes of a refused Google sign-in (the callback response). */
export type GoogleSignInErrorCode =
  | "GOOGLE_EMAIL_UNVERIFIED"
  | "EMAIL_REGISTERED_WITH_PASSWORD"
  | "EMAIL_REGISTERED_WITH_OTHER_GOOGLE"
  /** HEL-562: the account asked to be deleted while this sign-in was running. */
  | "SIGN_IN_INTERRUPTED";

/** Code of a refused password sign-up on an email a Google account holds (the register response). */
export const EMAIL_REGISTERED_WITH_GOOGLE = "EMAIL_REGISTERED_WITH_GOOGLE";

/** Rejection value `handleOAuthCallback` uses for anything that is not a coded Google refusal. */
export const OAUTH_GENERIC_FAILURE = "OAuth sign-in failed.";

/** The `/login?error=` value for each refusal, and the generic one. */
const LOGIN_ERROR_VALUE: Record<GoogleSignInErrorCode, string> = {
  GOOGLE_EMAIL_UNVERIFIED: "google_email_unverified",
  EMAIL_REGISTERED_WITH_PASSWORD: "email_registered_with_password",
  EMAIL_REGISTERED_WITH_OTHER_GOOGLE: "email_registered_with_other_google",
  SIGN_IN_INTERRUPTED: "sign_in_interrupted",
};

const LOGIN_ERROR_MESSAGE: Record<string, string> = {
  oauth_failed: "Google sign-in failed. Please try again.",
  google_email_unverified:
    "Your Google account's email address is not verified. Verify it with Google, then try again.",
  email_registered_with_password:
    "An account with this email already exists. Sign in with your email and password.",
  email_registered_with_other_google:
    "This email is already used by a different Google account. Sign in with the Google account you used before.",
  sign_in_interrupted: "Sign-in did not finish. Try again.",
};

export function isGoogleSignInErrorCode(value: unknown): value is GoogleSignInErrorCode {
  return typeof value === "string" && value in LOGIN_ERROR_VALUE;
}

/** The `error` query value the callback page sends to `/login` for a `handleOAuthCallback` rejection. */
export function loginErrorValueFor(rejection: unknown): string {
  return isGoogleSignInErrorCode(rejection) ? LOGIN_ERROR_VALUE[rejection] : "oauth_failed";
}

/** The message `LoginPage` shows for an `error` query value; an unknown or absent value shows nothing. */
export function loginErrorMessage(value: string | null): string | null {
  return value !== null && Object.prototype.hasOwnProperty.call(LOGIN_ERROR_MESSAGE, value)
    ? LOGIN_ERROR_MESSAGE[value]
    : null;
}
