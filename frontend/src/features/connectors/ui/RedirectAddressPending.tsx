import { SIGN_IN_NOT_SET_UP } from "../authorizationCode";
import type { RedirectAddress } from "../hooks/useRedirectAddress";
import "./ConnectorCredentialField.css";

/** Shown instead of the sign-in fields until the server has answered its redirect address. */
export function RedirectAddressPending({ redirect }: { redirect: RedirectAddress }) {
  if (redirect.status === "unavailable") {
    return <p className="connector-credential-field__note">{SIGN_IN_NOT_SET_UP}</p>;
  }
  if (redirect.status === "error") {
    return (
      <>
        <p className="connector-credential-field__note">Could not read the redirect address.</p>
        <button type="button" className="connectors-page__btn" onClick={redirect.retry}>
          Retry
        </button>
      </>
    );
  }
  return <p className="connector-credential-field__note">Checking the redirect address…</p>;
}
