// The edit form's credential row: the masked placeholder with its replace action, or the input a move asks for.

import { FormField, TextField } from "../../../shared/ui/index";
import { originOf, sameOrigin } from "../connectorOrigin";
import type { Connector } from "../types/connector";

interface EditConnectorCredentialProps {
  /** The stored connector as it is now. */
  connector: Connector;
  typedUrl: string;
  asks: boolean;
  credential: string;
  onCredentialChange: (value: string) => void;
  canRotate: boolean;
  signsIn: boolean;
  onReplace: () => void;
}

export function EditConnectorCredential({
  connector,
  typedUrl,
  asks,
  credential,
  onCredentialChange,
  canRotate,
  signsIn,
  onReplace,
}: EditConnectorCredentialProps) {
  if (asks) {
    const moved = !sameOrigin(connector.baseUrl, typedUrl);
    return (
      <FormField
        label="Credential"
        htmlFor="edit-connector-credential"
        hintId="edit-connector-credential-hint"
        hint={`${moved ? "This is another address, so enter" : "Enter"} the credential again. It will be sent to ${originOf(typedUrl)}.`}
      >
        <TextField
          id="edit-connector-credential"
          type="password"
          mono
          required
          autoComplete="off"
          aria-describedby="edit-connector-credential-hint"
          value={credential}
          onChange={(e) => onCredentialChange(e.target.value)}
        />
      </FormField>
    );
  }

  const authType = connector.config.authType;
  // A pending Connector has nothing to replace yet: the server refuses it.
  const waiting = canRotate && connector.pending;
  const hint = waiting
    ? "This connector is waiting for its credential."
    : canRotate
      ? signsIn
        ? "The client secret is never shown again."
        : "The credential is never shown after creation."
      : authType === "oauth2"
        ? "This connector reads with your connected Google account; it holds no credential."
        : "This connector has no authentication configured.";

  return (
    <FormField label={signsIn ? "Client secret" : "Credential"} hint={hint}>
      <div className="connectors-page__credential-row">
        {/* HEL-514: only a stored credential gets the masked placeholder; oauth2 and none have none. */}
        {canRotate && !waiting && (
          <>
            <span className="connectors-page__credential-mask" aria-hidden="true">
              ••••••••
            </span>
            <button
              type="button"
              className="connectors-page__btn connectors-page__btn--secondary"
              onClick={onReplace}
            >
              {signsIn ? "Change sign-in settings" : "Replace credential"}
            </button>
          </>
        )}
      </div>
    </FormField>
  );
}
