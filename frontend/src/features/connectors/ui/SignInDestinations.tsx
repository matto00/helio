// HEL-595, HEL-2275: where a sign-in connector's secret and tokens go, told to the person before they type the secret or leave to sign in.
// Labelled rows, never a sentence: whoever prepared the Connector chose the client ID, so it stands last, in its own place, and none of
// Helio's words follow it.

import { useLayoutEffect, useRef, useState } from "react";

import "./ConnectorCompletionPage.css";
import { RedirectAddressCopy } from "./RedirectAddressField";

/** What the secret field's `aria-describedby` names: the address rows, label then origin. Not the client ID row: a description is heard
 *  as one run of text, in which nothing would mark chosen text. */
export const describedByRows = (id: string, signsInAtProvider = false) =>
  [
    ...(signsInAtProvider ? ["authorization-label", "authorization"] : []),
    "secret-label",
    "secret",
    "token-label",
    "token",
  ]
    .map((part) => `${id}-${part}`)
    .join(" ");

interface SignInDestinationsProps {
  /** The prefix of the rows' ids. */
  id?: string;
  /** HEL-2275: the authorization URL's origin, where the person signs in. */
  authorizationDestination?: string;
  /** The token URL's origin, which gets the client secret. */
  secretDestination: string;
  /** The base URL's origin, which gets the access token. */
  tokenDestination: string;
  /** HEL-2275: the address to register with the provider, with a way to copy it. */
  redirectAddress?: string;
  clientId?: string;
}

export function SignInDestinations({
  id = "sign-in-destination",
  authorizationDestination,
  secretDestination,
  tokenDestination,
  redirectAddress,
  clientId,
}: SignInDestinationsProps) {
  const value = useRef<HTMLElement>(null);
  const [expanded, setExpanded] = useState(false);
  const [overflows, setOverflows] = useState(false);

  // Measured while clamped: more text than the two lines shown. A change of width changes the answer.
  useLayoutEffect(() => {
    if (expanded) return;
    const element = value.current;
    if (!element) return;
    const measure = () => setOverflows(element.scrollHeight > element.clientHeight);
    measure();
    void document.fonts?.ready.then(measure);
    window.addEventListener("resize", measure);
    return () => window.removeEventListener("resize", measure);
  }, [clientId, expanded]);

  return (
    <div className="connector-completion__rows">
      <dl>
        {authorizationDestination !== undefined && (
          <>
            <dt className="eyebrow" id={`${id}-authorization-label`}>
              You sign in at
            </dt>
            <dd id={`${id}-authorization`}>
              <bdi>{authorizationDestination}</bdi>
            </dd>
          </>
        )}
        <dt className="eyebrow" id={`${id}-secret-label`}>
          Client secret goes to
        </dt>
        <dd id={`${id}-secret`}>
          <bdi>{secretDestination}</bdi>
        </dd>
        <dt className="eyebrow" id={`${id}-token-label`}>
          Access token goes to
        </dt>
        <dd id={`${id}-token`}>
          <bdi>{tokenDestination}</bdi>
        </dd>
        {redirectAddress !== undefined && (
          <>
            <dt className="eyebrow">Redirect address to register</dt>
            <dd>
              <bdi>{redirectAddress}</bdi>
              <RedirectAddressCopy address={redirectAddress} />
            </dd>
          </>
        )}
        {clientId !== undefined && (
          <>
            <dt className="eyebrow">Client ID</dt>
            <dd className="connector-completion__client-id">
              <bdi
                ref={value}
                id={`${id}-client-id`}
                className={expanded ? undefined : "connector-completion__clamped"}
              >
                {clientId}
              </bdi>
            </dd>
          </>
        )}
      </dl>
      {overflows && (
        <button
          type="button"
          className="auth-link-btn connector-completion__show-all"
          aria-expanded={expanded}
          aria-controls={`${id}-client-id`}
          onClick={() => setExpanded((open) => !open)}
        >
          {expanded ? "Show less" : "Show all"}
        </button>
      )}
    </div>
  );
}
