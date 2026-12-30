// HEL-824 task 4.6: rotate flow — reuses `ConnectorCredentialField` in
// "rotate" mode, explicit irreversibility copy, submits
// `PUT /api/connectors/:id/credential`, returns to the masked-placeholder
// state (the EditConnectorModal it's opened from) on success.

import { useState, type FormEvent } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { Modal } from "../../../shared/ui/index";
import { InlineError } from "../../../shared/chrome/InlineError";
import { originOf } from "../connectorOrigin";
import { rotateConnectorCredential } from "../state/connectorsSlice";
import type { Connector } from "../types/connector";
import {
  ConnectorCredentialField,
  emptyConnectorCredentialFieldValue,
} from "./ConnectorCredentialField";
// The connector forms' field stack (`.create-connector-form`).
import "./CreateConnectorModal.css";
import "./ConnectorAddress.css";

interface RotateCredentialModalProps {
  connector: Connector;
  /** HEL-2274: the stored address the person was shown. It is named here and sent along, so the server can tell if it moved. */
  shownBaseUrl: string;
  /** HEL-2274: an address to save together with the new credential. */
  baseUrl?: string;
  /** HEL-2274: reads the Connector again after a `409`, so `shownBaseUrl` is the fresh one; a message when the address changed. */
  onConflict: () => Promise<string | null>;
  onClose: () => void;
}

export function RotateCredentialModal({
  connector,
  shownBaseUrl,
  baseUrl,
  onConflict,
  onClose,
}: RotateCredentialModalProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();

  const [value, setValue] = useState({
    ...emptyConnectorCredentialFieldValue(),
    authType: connector.config.authType,
  });
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (value.credential.trim() === "") {
      setError("A new credential value is required.");
      return;
    }

    setIsSubmitting(true);
    setError(null);
    const result = await dispatch(
      rotateConnectorCredential({
        id: connector.id,
        request: {
          credential: value.credential,
          ...(baseUrl === undefined ? {} : { baseUrl }),
          expectedBaseUrl: shownBaseUrl,
        },
      }),
    );

    if (rotateConnectorCredential.fulfilled.match(result)) {
      pushToast({ variant: "success", message: `Credential rotated for "${connector.name}".` });
      onClose();
    } else {
      const changed = result.meta.status === 409 ? await onConflict() : null;
      setError(changed ?? result.payload ?? "Failed to rotate credential.");
    }
    setIsSubmitting(false);
  }

  return (
    <Modal
      title={`Replace credential for ${connector.name}`}
      className="connector-address-dialog"
      // HEL-824 skeptic-final-1.md non-blocking suggestion: the
      // irreversibility warning used to appear here AND again in
      // `ConnectorCredentialField`'s own hint below the credential input --
      // trimmed to state it once. This description now covers the
      // "automatically picked up by dependents" point the field-level hint
      // doesn't; the field-level hint (rotate mode) keeps the
      // irreversibility statement, since it's the more contextually
      // relevant of the two locations (right next to the input the user is
      // about to submit).
      description={
        baseUrl === undefined
          ? `It will be sent to ${originOf(shownBaseUrl)}. Dependent sources pick up the new value automatically once this is saved.`
          : `The base URL ${baseUrl} is saved together with this credential. Dependent sources pick up both.`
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
            form="rotate-credential-form"
            className="connectors-page__btn connectors-page__btn--primary"
            disabled={isSubmitting || value.credential.trim() === ""}
          >
            {isSubmitting ? "Replacing…" : "Replace credential"}
          </button>
        </>
      }
    >
      <form
        id="rotate-credential-form"
        className="create-connector-form"
        onSubmit={(e) => void handleSubmit(e)}
        noValidate
      >
        <ConnectorCredentialField
          value={value}
          onChange={setValue}
          mode="rotate"
          idPrefix="rotate-connector"
        />
        <InlineError error={error} />
      </form>
    </Modal>
  );
}
