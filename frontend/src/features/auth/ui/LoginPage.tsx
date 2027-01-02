import { type FormEvent, useEffect, useState } from "react";
import { Link, useLocation, useNavigate, useSearchParams } from "react-router-dom";
import type { Location } from "react-router-dom";

import { TextField } from "../../../shared/ui/index";
import { OrbitMark } from "../../../shared/chrome/OrbitMark";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { isMfaRequiredResponse, login } from "../state/authSlice";
import {
  RESET_UNAVAILABLE_MESSAGE,
  usePasswordResetAvailability,
} from "../passwordReset/usePasswordResetAvailability";
import { loginErrorMessage } from "../utils/authErrorCodes";
import { GoogleSignInButton, GoogleSignInError } from "./GoogleSignInButton";
import { LegalLinks } from "./LegalLinks";
import { useGoogleSignIn } from "./useGoogleSignIn";
import "./auth.css";

interface AuthLocationState {
  from?: Location;
}

/** Reduces a react-router `Location` back to a navigable path string. */
function pathFromLocation(location: Location): string {
  return `${location.pathname}${location.search}${location.hash}`;
}

export function LoginPage() {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams] = useSearchParams();
  const submitStatus = useAppSelector((state) => state.auth.submitStatus);
  const resetAvailability = usePasswordResetAvailability();

  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);

  // F-081: ProtectedRoute redirects here with `state={{ from: location }}`
  // so a login triggered by a deep link (or an expired session on a detail
  // page) lands the visitor back where they were, not on the dashboards home.
  const from = (location.state as AuthLocationState | null)?.from;
  // HEL-562: after an account deletion there is no page to go back to, so the bounce's `from` is dropped.
  const accountDeleted = useAppSelector((state) => state.auth.accountDeletedNotice === true);
  useEffect(() => {
    if (accountDeleted && from) void navigate("/login", { replace: true });
  }, [accountDeleted, from, navigate]);
  const google = useGoogleSignIn(from ? pathFromLocation(from) : null);

  const isLoading = submitStatus === "loading";
  // HEL-1856: one distinct message per `?error=` value; an unknown value shows nothing.
  const oauthError = loginErrorMessage(searchParams.get("error"));

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    google.clearError();
    const result = await dispatch(login({ email, password }));
    if (login.fulfilled.match(result)) {
      // HEL-702: MFA-enabled accounts get a pending challenge instead of a
      // session — route to the verification step rather than the app.
      // HEL-1709: `from` rides along to the verification step so MFA does not drop the deep link.
      if (isMfaRequiredResponse(result.payload)) {
        void navigate("/login/verify", { state: from ? { from } : undefined });
      } else {
        void navigate(from ? pathFromLocation(from) : "/home");
      }
    } else {
      setError((result.payload as string | undefined) ?? "Login failed.");
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-card__brand">
          <OrbitMark size={18} />
          <span className="auth-card__brand-name">Helio</span>
        </div>
        <h1 className="auth-card__title">Welcome back</h1>
        <p className="auth-card__subtitle">Sign in to your workspace</p>

        {accountDeleted && (
          <p className="auth-notice" role="status">
            Your account is deleted. Your data is being removed.
          </p>
        )}

        <form onSubmit={(e) => void handleSubmit(e)} noValidate>
          <div className="auth-field">
            <label className="eyebrow" htmlFor="email">
              Email
            </label>
            <TextField
              id="email"
              type="email"
              autoComplete="email"
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              required
            />
          </div>

          <div className="auth-field">
            <label className="eyebrow" htmlFor="password">
              Password
            </label>
            <TextField
              id="password"
              type="password"
              autoComplete="current-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              required
            />
          </div>

          {/* HEL-1716: the reset link, or the honest reason there is none on this server. */}
          {resetAvailability === "unavailable" ? (
            <p className="auth-footer">{RESET_UNAVAILABLE_MESSAGE}</p>
          ) : (
            <p className="auth-footer">
              <Link to="/forgot-password">Forgot password?</Link>
            </p>
          )}

          <button type="submit" className="auth-submit" disabled={isLoading}>
            {isLoading ? "Signing in…" : "Sign in"}
          </button>

          {error && <div className="auth-error">{error}</div>}
        </form>

        {oauthError && <div className="auth-error">{oauthError}</div>}

        <div className="auth-divider">or</div>

        {/* HEL-1857: the hook stashes `from` (F-081), starts the flow and navigates to the consent URL. */}
        <GoogleSignInButton google={google} />
        <GoogleSignInError error={google.error} />

        <p className="auth-footer">
          Don&rsquo;t have an account?{" "}
          <Link to="/register" state={from ? { from } : undefined}>
            Create one
          </Link>
        </p>
        <LegalLinks />
      </div>
    </div>
  );
}
