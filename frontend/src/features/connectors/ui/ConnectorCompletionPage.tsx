// HEL-955 design.md D8: the out-of-band completion page -- reached at
// `/connectors/complete#token=...`, OUTSIDE `ProtectedRoute` (AppRoutes.tsx's public-dashboard
// precedent), so an unauthenticated human handed this link never gets redirected to /login.
// Submission goes through `connectorCompletionService.ts` -- an UNAUTHENTICATED call, never the
// authenticated `connectorEntityService` thunks. The credential lives in local `useState` for
// the submit's lifetime only. Mirrors LoginPage.tsx's markup/class conventions (`auth-page`/
// `auth-card`/`auth-field`/`auth-submit`) since this is the same "unauthenticated standalone
// form" shape.
//
// HEL-1925: the token rides the URL FRAGMENT, which a browser never sends in a request, so it
// reaches no host's access log (a legacy `?token=` link is still read, for links minted before
// this change). It is captured into state once, then the history entry is replaced with the bare
// path so it leaves the address bar and the tab's back/forward entry. In memory only: never
// written to any storage, so a reload after the strip shows the "open the original link" message.
//
// Evaluation-1.md CR4: this page used to collect an "Authentication type" selection and then
// discard it -- the credential field's label changed to match the human's own selection, but
// the submission never carried it and the bound credential's actual shape was whatever the
// pending row already persisted (design.md D9). That is user-visible misinformation in a
// security flow. Fixed per D9's own stated resolution: the page now fetches the pending
// Connector's INTENDED auth shape (`POST /api/connectors/completion/lookup`, token in the body, HEL-1010) and renders the
// credential field from IT, not from a form the human fills in and this page then ignores.

import { isAxiosError } from "axios";
import { type FormEvent, useEffect, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";

import { AUTHORIZATION_CODE } from "../authorizationCode";
import { CLIENT_CREDENTIALS } from "../clientCredentials";
import { useNoReferrer } from "../../../hosting/useNoReferrer";
import { TextField } from "../../../shared/ui/index";
import { OrbitMark } from "../../../shared/chrome/OrbitMark";
import {
  completeConnector,
  getPendingConnectorAuthShape,
} from "../services/connectorCompletionService";
import "../../auth/ui/auth.css";
import "./ConnectorCompletionPage.css";
import { describedByRows, SignInDestinations } from "./SignInDestinations";

type ShapeStatus =
  | { kind: "loading" }
  | {
      kind: "loaded";
      authType: string;
      destination?: string;
      clientId?: string;
      apiDestination?: string;
      authorizationDestination?: string;
      redirectAddress?: string;
    }
  | { kind: "error" }
  | { kind: "busy" };

const BUSY_MESSAGE = "Too many requests right now. Try again shortly.";

function isTooManyRequests(failure: unknown): boolean {
  return isAxiosError(failure) && failure.response?.status === 429;
}

const COMPLETION_PATH = "/connectors/complete";

/** The token from the fragment (`#token=`, preferred) or the legacy `?token=` query; "" when absent. */
function tokenFromLocation(location: { hash: string; search: string }): string {
  return (
    new URLSearchParams(location.hash.replace(/^#/, "")).get("token") ||
    new URLSearchParams(location.search).get("token") ||
    ""
  );
}

export function ConnectorCompletionPage() {
  useNoReferrer();
  const location = useLocation();
  const navigate = useNavigate();
  // Captured in state: the strip below empties the URL, and the form must keep the token it read.
  const [token, setToken] = useState(() => tokenFromLocation(location));
  const incoming = tokenFromLocation(location);
  // A fragment link opened in a tab already on this page is a same-document navigation (no remount):
  // adopt the token that arrives after mount instead of stripping it unread.
  if (incoming !== "" && incoming !== token) setToken(incoming);

  useEffect(() => {
    if (incoming !== "") navigate({ pathname: COMPLETION_PATH }, { replace: true });
  }, [incoming, navigate]);

  // Keyed by token so a different token starts from a clean form (shape, credential, submit status).
  return <CompletionForm key={token} token={token} />;
}

function CompletionForm({ token }: { token: string }) {
  const [shape, setShape] = useState<ShapeStatus>({ kind: "loading" });
  const [credential, setCredential] = useState("");
  const [submitStatus, setSubmitStatus] = useState<
    "idle" | "loading" | "success" | "error" | "busy"
  >("idle");
  // HEL-837: bumped by "Try again" after a 429 on the read (the token left the address bar, so a reload could not retry).
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (!token) return;
    let cancelled = false;
    getPendingConnectorAuthShape(token)
      .then((result) => {
        if (!cancelled) setShape({ kind: "loaded", ...result });
      })
      .catch((failure: unknown) => {
        if (!cancelled) setShape(isTooManyRequests(failure) ? { kind: "busy" } : { kind: "error" });
      });
    return () => {
      cancelled = true;
    };
  }, [token, attempt]);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setSubmitStatus("loading");
    try {
      await completeConnector({ token, credential });
      setSubmitStatus("success");
    } catch (failure) {
      // design.md D5: every failure mode (unknown/expired/consumed/superseded token, wrong
      // owner, encryption failure) surfaces as the SAME generic message -- never distinguished.
      // The one exception (HEL-837) is a 429: the address limit answers before the token is read, so it says nothing
      // about the link, and the form stays usable.
      setSubmitStatus(isTooManyRequests(failure) ? "busy" : "error");
    }
  }

  // HEL-595: the person typing a client secret chose neither where it goes nor where the access token goes, so the page says both, and
  // asks for nothing when it cannot.
  // HEL-2275: the same for a sign-in connector, which also needs where the person signs in and the address to register.
  const signsInAtProvider = shape.kind === "loaded" && shape.authType === AUTHORIZATION_CODE;
  const signIn =
    shape.kind === "loaded" && (shape.authType === CLIENT_CREDENTIALS || signsInAtProvider)
      ? shape
      : null;
  const unusable =
    signIn !== null &&
    !(
      signIn.destination &&
      signIn.apiDestination &&
      (!signsInAtProvider || (signIn.authorizationDestination && signIn.redirectAddress))
    );
  const credentialLabel = signIn
    ? "Client secret"
    : shape.kind === "loaded" && shape.authType === "api_key"
      ? "API key value"
      : "Bearer token value";
  const destination = shape.kind === "loaded" ? shape.destination : undefined;

  return (
    <div className="auth-page">
      <div className="auth-card">
        <div className="auth-card__brand">
          <OrbitMark size={18} />
          <span className="auth-card__brand-name">Helio</span>
        </div>
        <h1 className="auth-card__title">Complete Connector setup</h1>

        {!token ? (
          <p className="auth-card__subtitle">
            This link is missing its completion token. Open the original link again.
          </p>
        ) : submitStatus === "success" && signsInAtProvider ? (
          <p className="auth-card__subtitle">
            Client secret saved. To finish, the connector&apos;s owner signs in on the{" "}
            <Link to="/connectors">Connectors page</Link> in Helio.
          </p>
        ) : submitStatus === "success" ? (
          <p className="auth-card__subtitle">
            {signIn ? "Client secret" : "Credential"} submitted. The Connector is now ready to use —
            you can close this page.
          </p>
        ) : shape.kind === "loading" ? (
          <p className="auth-card__subtitle">Loading…</p>
        ) : shape.kind === "busy" ? (
          <>
            <p role="alert" className="auth-error">
              {BUSY_MESSAGE}
            </p>
            <button
              type="button"
              className="auth-submit"
              onClick={() => {
                setShape({ kind: "loading" });
                setAttempt((n) => n + 1);
              }}
            >
              Try again
            </button>
          </>
        ) : shape.kind === "error" ? (
          <p role="alert" className="auth-error">
            This completion link is invalid or has expired. Ask for a new one.
          </p>
        ) : unusable ? (
          <p role="alert" className="auth-error">
            This completion link cannot be used. Ask for a new one.
          </p>
        ) : (
          <>
            <p className="auth-card__subtitle">
              A {signIn ? "client secret" : "credential"} is needed to finish setting up this
              Connector.
            </p>
            <form onSubmit={(e) => void handleSubmit(e)} noValidate>
              {signIn?.destination && signIn.apiDestination ? (
                <SignInDestinations
                  id="completion-destination"
                  authorizationDestination={
                    signsInAtProvider ? signIn.authorizationDestination : undefined
                  }
                  secretDestination={signIn.destination}
                  tokenDestination={signIn.apiDestination}
                  redirectAddress={signsInAtProvider ? signIn.redirectAddress : undefined}
                  clientId={signIn.clientId ?? ""}
                />
              ) : (
                destination && (
                  <p id="completion-destination" className="connector-completion__destination">
                    Helio will send this credential to {destination}.
                  </p>
                )
              )}
              <div className="auth-field">
                <label className="eyebrow" htmlFor="completion-credential">
                  {credentialLabel}
                </label>
                <TextField
                  id="completion-credential"
                  type="password"
                  mono
                  autoComplete="off"
                  aria-describedby={
                    signIn
                      ? describedByRows("completion-destination", signsInAtProvider)
                      : destination
                        ? "completion-destination"
                        : undefined
                  }
                  value={credential}
                  onChange={(e) => setCredential(e.target.value)}
                  required
                />
              </div>
              {submitStatus === "busy" && (
                <p role="alert" className="auth-error">
                  {BUSY_MESSAGE}
                </p>
              )}
              {submitStatus === "error" && (
                <p role="alert" className="auth-error">
                  This completion link is invalid or has expired. Ask for a new one.
                </p>
              )}
              <button
                type="submit"
                className="auth-submit"
                disabled={submitStatus === "loading" || credential.trim().length === 0}
              >
                {submitStatus === "loading"
                  ? "Submitting…"
                  : signIn
                    ? "Submit client secret"
                    : "Submit credential"}
              </button>
            </form>
          </>
        )}
      </div>
    </div>
  );
}
