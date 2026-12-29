// HEL-595, HEL-2275: the one way to change where a sign-in connector's secret goes. Base URL, sign-in settings and the secret, typed
// again, travel in one `PUT /api/connectors/:id/credential`, which applies them together.

import { useEffect, useRef, useState, type FormEvent } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { FormField, Modal, TextField } from "../../../shared/ui/index";
import "../../../shared/chrome/InlineError.css";
import {
  AUTHORIZATION_CODE,
  authorizationCodeFieldsOf,
  buildAuthorizationCode,
  isAuthorizationCodeComplete,
  type AuthorizationCodeFields,
} from "../authorizationCode";
import {
  buildClientCredentials,
  clientCredentialsFieldsOf,
  CLIENT_CREDENTIALS,
  isClientCredentialsComplete,
} from "../clientCredentials";
import { originOf } from "../connectorOrigin";
import { fetchConnectors, rotateConnectorCredential } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import {
  ConnectorCredentialField,
  emptyConnectorCredentialFieldValue,
  type ConnectorCredentialFieldValue,
} from "./ConnectorCredentialField";
import "./CreateConnectorModal.css";

interface Stored {
  baseUrl: string;
  /** `authorizationUrl` is empty for a client-credentials connector, which has none. */
  settings: AuthorizationCodeFields;
}

const storedOf = (connector: Connector): Stored => ({
  baseUrl: connector.baseUrl,
  settings:
    connector.config.authType === AUTHORIZATION_CODE
      ? authorizationCodeFieldsOf(connector)
      : { authorizationUrl: "", ...clientCredentialsFieldsOf(connector) },
});

/** The settings block of the form's own type. */
const typedSettings = (value: ConnectorCredentialFieldValue): AuthorizationCodeFields =>
  value.authType === AUTHORIZATION_CODE
    ? value.authorizationCode
    : { authorizationUrl: "", ...value.clientCredentials };

/** Each field judged on its own: one still as last shown takes the stored value, an edited one stays. */
function untouchedReplaced(
  typed: AuthorizationCodeFields,
  shown: AuthorizationCodeFields,
  now: AuthorizationCodeFields,
): AuthorizationCodeFields {
  const pick = <K extends keyof AuthorizationCodeFields>(key: K) =>
    typed[key] === shown[key] ? now[key] : typed[key];
  return {
    authorizationUrl: pick("authorizationUrl"),
    tokenUrl: pick("tokenUrl"),
    clientId: pick("clientId"),
    scope: pick("scope"),
    clientAuth: pick("clientAuth"),
  };
}

/** A changed address as a sentence may name it: by its origin only, since a path can carry words. The field shows the whole URL. */
function placeOf(shown: string, now: string): string {
  return originOf(now) === originOf(shown) ? `another path on ${originOf(now)}` : originOf(now);
}

/** Names every stored address that changed, the token URL (where the secret goes) first; `null` when nothing changed. */
function changeMessage(shown: Stored, now: Stored): string | null {
  const addresses: string[] = [];
  if (now.settings.tokenUrl !== shown.settings.tokenUrl) {
    addresses.push(
      `token URL changed to ${placeOf(shown.settings.tokenUrl, now.settings.tokenUrl)}`,
    );
  }
  if (now.settings.authorizationUrl !== shown.settings.authorizationUrl) {
    addresses.push(
      `authorization URL changed to ${placeOf(shown.settings.authorizationUrl, now.settings.authorizationUrl)}`,
    );
  }
  if (now.baseUrl !== shown.baseUrl) {
    addresses.push(`address changed to ${placeOf(shown.baseUrl, now.baseUrl)}`);
  }
  if (addresses.length > 0) {
    const them = addresses.length === 1 ? "it" : "them";
    return `This connector's ${addresses.join(" and its ")}. Check ${them}, then try again.`;
  }
  const settingsChanged =
    now.settings.clientId !== shown.settings.clientId ||
    now.settings.scope !== shown.settings.scope ||
    now.settings.clientAuth !== shown.settings.clientAuth;
  return settingsChanged
    ? "This connector's sign-in settings changed. Check them, then try again."
    : null;
}

interface ChangeSignInModalProps {
  connector: Connector;
  /** The base URL as the edit form holds it, so an address typed there carries over. */
  initialBaseUrl: string;
  /** The connector as saved, before `onClose`. */
  onSaved: (saved: Connector) => void;
  onClose: () => void;
}

export function ChangeSignInModal({
  connector,
  initialBaseUrl,
  onSaved,
  onClose,
}: ChangeSignInModalProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const signsInAtProvider = connector.config.authType === AUTHORIZATION_CODE;

  const [baseUrl, setBaseUrl] = useState(initialBaseUrl);
  const [value, setValue] = useState<ConnectorCredentialFieldValue>(() => ({
    ...emptyConnectorCredentialFieldValue(),
    ...(signsInAtProvider
      ? { authType: AUTHORIZATION_CODE, authorizationCode: authorizationCodeFieldsOf(connector) }
      : { authType: CLIENT_CREDENTIALS, clientCredentials: clientCredentialsFieldsOf(connector) }),
  }));
  // HEL-595: the stored values this dialog last showed: those it was opened on, or last read. The secret is sent as being for these
  // addresses.
  const [shown, setShown] = useState(() => storedOf(connector));
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const errorRef = useRef<HTMLParagraphElement>(null);

  // The message ends a scrolling form; taking focus brings it into view.
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  /** After a `409`: every field the person left as shown takes the stored value, and every edited one stays. */
  async function readAgain(): Promise<string | null> {
    const result = await dispatch(fetchConnectors());
    if (!fetchConnectors.fulfilled.match(result)) return null;
    const fresh = result.payload.find((c) => c.id === connector.id);
    // A connector that no longer signs in this way has nothing to fill the form with: the server's message stands.
    if (fresh === undefined || fresh.config.authType !== connector.config.authType) return null;
    const now = storedOf(fresh);
    setBaseUrl((typed) => (typed === shown.baseUrl ? now.baseUrl : typed));
    setValue((typed) => {
      const merged = untouchedReplaced(typedSettings(typed), shown.settings, now.settings);
      const { authorizationUrl: _url, ...client } = merged;
      return signsInAtProvider
        ? { ...typed, authorizationCode: merged }
        : { ...typed, clientCredentials: client };
    });
    setShown(now);
    return changeMessage(shown, now);
  }

  const complete = signsInAtProvider
    ? isAuthorizationCodeComplete(value.authorizationCode)
    : isClientCredentialsComplete(value.clientCredentials);
  const incomplete = baseUrl.trim() === "" || value.credential.trim() === "" || !complete;

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (incomplete) return;

    setIsSubmitting(true);
    setError(null);
    const result = await dispatch(
      rotateConnectorCredential({
        id: connector.id,
        request: {
          credential: value.credential,
          baseUrl: baseUrl.trim(),
          expectedBaseUrl: shown.baseUrl,
          ...(signsInAtProvider
            ? { authorizationCode: buildAuthorizationCode(value.authorizationCode) }
            : { clientCredentials: buildClientCredentials(value.clientCredentials) }),
          expectedTokenUrl: shown.settings.tokenUrl,
        },
      }),
    );

    if (rotateConnectorCredential.fulfilled.match(result)) {
      pushToast({
        variant: "success",
        message: `Sign-in settings saved for "${connector.name}".`,
      });
      onSaved(result.payload);
      onClose();
    } else {
      const changed = result.meta.status === 409 ? await readAgain() : null;
      setError(changed ?? result.payload ?? "Failed to change the sign-in settings.");
    }
    setIsSubmitting(false);
  }

  const description =
    "Enter the client secret again: Helio only sends a stored secret to the addresses it was given for.";

  return (
    <Modal
      title={`Change sign-in settings for ${connector.name}`}
      description={
        signsInAtProvider
          ? `${description} Saving another address, client ID or scope ends the sign-in.`
          : description
      }
      open
      onClose={onClose}
      footer={
        <>
          <button type="button" className="connectors-page__btn" onClick={onClose}>
            Cancel
          </button>
          <button
            type="submit"
            form="change-sign-in-form"
            className="connectors-page__btn connectors-page__btn--primary"
            disabled={isSubmitting || incomplete}
          >
            {isSubmitting ? "Saving…" : "Save sign-in settings"}
          </button>
        </>
      }
    >
      <form
        id="change-sign-in-form"
        className="create-connector-form"
        onSubmit={(e) => void handleSubmit(e)}
        noValidate
      >
        <FormField label="Base URL" htmlFor="change-sign-in-base-url">
          <TextField
            id="change-sign-in-base-url"
            type="url"
            value={baseUrl}
            onChange={(e) => setBaseUrl(e.target.value)}
          />
        </FormField>
        <ConnectorCredentialField
          value={value}
          onChange={setValue}
          mode="rotate"
          idPrefix="change-sign-in"
          disabled={isSubmitting}
        />
        {error && (
          <p ref={errorRef} tabIndex={-1} className="inline-error" role="alert">
            {error}
          </p>
        )}
      </form>
    </Modal>
  );
}
