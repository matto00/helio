// HEL-595: the one way to change where a client-credentials connector's secret goes. Base URL, sign-in settings and the secret, typed
// again, travel in one `PUT /api/connectors/:id/credential`, which applies them together.

import { useEffect, useRef, useState, type FormEvent } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { FormField, Modal, TextField } from "../../../shared/ui/index";
import "../../../shared/chrome/InlineError.css";
import {
  buildClientCredentials,
  clientCredentialsFieldsOf,
  CLIENT_CREDENTIALS,
  isClientCredentialsComplete,
  type ClientCredentialsFields,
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
  settings: ClientCredentialsFields;
}

const storedOf = (connector: Connector): Stored => ({
  baseUrl: connector.baseUrl,
  settings: clientCredentialsFieldsOf(connector),
});

/** Each field judged on its own: one still as last shown takes the stored value, an edited one stays. */
function untouchedReplaced(
  typed: ClientCredentialsFields,
  shown: ClientCredentialsFields,
  now: ClientCredentialsFields,
): ClientCredentialsFields {
  return {
    tokenUrl: typed.tokenUrl === shown.tokenUrl ? now.tokenUrl : typed.tokenUrl,
    clientId: typed.clientId === shown.clientId ? now.clientId : typed.clientId,
    scope: typed.scope === shown.scope ? now.scope : typed.scope,
    clientAuth: typed.clientAuth === shown.clientAuth ? now.clientAuth : typed.clientAuth,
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

  const [baseUrl, setBaseUrl] = useState(initialBaseUrl);
  const [value, setValue] = useState<ConnectorCredentialFieldValue>(() => ({
    ...emptyConnectorCredentialFieldValue(),
    authType: CLIENT_CREDENTIALS,
    clientCredentials: clientCredentialsFieldsOf(connector),
  }));
  // HEL-595: the stored values this dialog last showed: those it was opened on, or last read. The secret is sent as being for these
  // two addresses.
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
    if (fresh === undefined || fresh.config.authType !== CLIENT_CREDENTIALS) return null;
    const now = storedOf(fresh);
    setBaseUrl((typed) => (typed === shown.baseUrl ? now.baseUrl : typed));
    setValue((typed) => ({
      ...typed,
      clientCredentials: untouchedReplaced(typed.clientCredentials, shown.settings, now.settings),
    }));
    setShown(now);
    return changeMessage(shown, now);
  }

  const incomplete =
    baseUrl.trim() === "" ||
    value.credential.trim() === "" ||
    !isClientCredentialsComplete(value.clientCredentials);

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
          clientCredentials: buildClientCredentials(value.clientCredentials),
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

  return (
    <Modal
      title={`Change sign-in settings for ${connector.name}`}
      description="Enter the client secret again: Helio only sends a stored secret to the addresses it was given for."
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
