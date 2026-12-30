// HEL-2275: the owner's sign-in at the connector's provider: its state, the three addresses it involves, and Sign in or Disconnect.

import { isAxiosError } from "axios";
import { useEffect, useMemo, useRef, useState } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { InlineError } from "../../../shared/chrome/InlineError";
import { OAuthGrantPanel, type OAuthGrantWording } from "../../sources/oauthGrant/OAuthGrantPanel";
import { useOAuthGrant, type OAuthGrantApi } from "../../sources/oauthGrant/useOAuthGrant";
import { SIGN_IN_NOT_SET_UP } from "../authorizationCode";
import { originOf } from "../connectorOrigin";
import {
  disconnectSignIn,
  getConnector,
  redirectToProvider,
  startSignIn,
} from "../services/connectorSignInService";
import { keepName } from "../signInReturnState";
import { fetchConnectors } from "../state/connectorsSlice";
import type { Connector, ConnectorSignIn } from "../types/connector";
import { SignInDestinations } from "./SignInDestinations";
import "./ConnectorSignInSection.css";

type SignInStatus = Partial<ConnectorSignIn> & { connected: boolean };

/** A refused token is still held (and tried by later reads), so it can still be disconnected. */
function statusOf(signIn: ConnectorSignIn | undefined): SignInStatus {
  return {
    ...signIn,
    connected: signIn?.state === "signed_in" || signIn?.reason === "refused",
  };
}

const PROVIDER_NOTE =
  "Disconnecting here doesn't withdraw the access you granted; you can withdraw it at the provider.";

function wordingFor(status: SignInStatus | null | undefined): OAuthGrantWording {
  const since = status?.signedInAt ? new Date(status.signedInAt).toLocaleString() : null;
  const connectedText =
    status?.reason === "refused"
      ? "The API refused this sign-in the last time it was used."
      : `Signed in${since ? ` since ${since}` : ""}. ${PROVIDER_NOTE}`;
  const invitation =
    status?.reason === "ended"
      ? "This sign-in was revoked or has expired."
      : "Sign in at the provider so Helio can read with your access.";
  return {
    product: "sign-in",
    account: "sign-in",
    connectedText,
    invitation,
    connectLabel: status?.reason === "ended" ? "Sign in again" : "Sign in",
    reconnectLabel: "Sign in again",
    keepConnectedText: true,
    unavailableText: SIGN_IN_NOT_SET_UP,
    disconnectWhenUnavailable: true,
  };
}

const NOT_FOLLOWED =
  "Helio did not open the sign-in page: the authorization URL is not an https address.";

function isNotSetUp(error: unknown): boolean {
  return (
    isAxiosError<{ code?: string }>(error) && error.response?.data?.code === "SIGN_IN_UNAVAILABLE"
  );
}

interface ConnectorSignInSectionProps {
  connector: Connector;
  /** The name typed in the form and not saved, kept across the sign-in; `null` when there is none. */
  unsavedName: string | null;
  /** The server has already said it is not set up for signing in, so no sign-in is offered. */
  notSetUp: boolean;
}

export function ConnectorSignInSection({
  connector,
  unsavedName,
  notSetUp,
}: ConnectorSignInSectionProps) {
  const dispatch = useAppDispatch();
  const id = connector.id;
  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  // Read when the browser leaves, which is after the start request answers.
  const latestName = useRef(unsavedName);
  useEffect(() => {
    latestName.current = unsavedName;
  });
  const [notFollowed, setNotFollowed] = useState(false);
  const api = useMemo<OAuthGrantApi<SignInStatus>>(
    () => ({
      getStatus: () => getConnector(id).then((c) => statusOf(c.signIn)),
      start: () => startSignIn(id),
      // The list's chip follows.
      disconnect: () => disconnectSignIn(id).then(() => void dispatch(fetchConnectors())),
      redirect: (url) => setNotFollowed(redirectToProvider(url) === false),
      isUnavailable: isNotSetUp,
      startFailedMessage: "Could not start the sign-in. Try again.",
      disconnectFailedMessage: "Could not disconnect. Try again.",
    }),
    [id, dispatch],
  );
  const grant = useOAuthGrant(api);
  const settings = connector.config.authorizationCode;

  return (
    <div className="connector-sign-in" role="group" aria-label="Sign-in">
      <p className="eyebrow">Sign-in</p>
      {settings && (
        <SignInDestinations
          authorizationDestination={originOf(settings.authorizationUrl)}
          secretDestination={originOf(settings.tokenUrl)}
          tokenDestination={originOf(connector.baseUrl)}
        />
      )}
      <OAuthGrantPanel
        grant={notSetUp ? { ...grant, unavailable: true } : grant}
        wording={wordingFor(grant.details)}
        classBase="connector-sign-in__grant"
        onConnect={() =>
          void grant.connect(() => {
            if (userId !== null) keepName(userId, id, latestName.current);
          })
        }
        showReconnect={grant.status === "connected"}
      />
      <InlineError error={notFollowed ? NOT_FOLLOWED : null} variant="banner" />
    </div>
  );
}
