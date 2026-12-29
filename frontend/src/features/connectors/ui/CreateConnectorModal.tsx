// HEL-824 task 4.4: create flow — mirrors AddSourceModal's modal pattern.
// No connection-test action here (design.md Decision 3b): a saved Connector
// is required before a test can run.

import { useEffect, useRef, useState, type FormEvent } from "react";

import { useAppDispatch } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { FormField, Modal, TextField } from "../../../shared/ui/index";
import { InlineError } from "../../../shared/chrome/InlineError";
import { createConnector } from "../state/connectorsSlice";
import { AUTHORIZATION_CODE } from "../authorizationCode";
import { isGenericBrand } from "../brandOfConnector";
import type { ConnectorBrand } from "../connectorBrands";
import { useRedirectAddress } from "../hooks/useRedirectAddress";
import type { KeyValueEntry } from "../../sources/hooks/useRestSourceForm";
import { buildConnectorConfig, credentialOf, credentialProblem } from "../connectorConfig";
import { hasHeaderError, normalizeHeaders } from "../connectorHeaders";
import type { Connector } from "../types/connector";
import { ConnectorAdvancedSection } from "./ConnectorAdvancedSection";
import "./CreateConnectorModal.css";
import {
  ConnectorCredentialField,
  emptyConnectorCredentialFieldValue,
} from "./ConnectorCredentialField";

interface CreateConnectorModalProps {
  /** HEL-514 D3: the brand being created (kind, pinned base URL, auth types, stored brand id). */
  brand: ConnectorBrand;
  onClose: () => void;
  /** HEL-827: called with the newly created Connector just before `onClose()`
   *  on success — lets a caller (e.g. the REST source form's Connector
   *  picker) select the new Connector without a racy re-read of
   *  `connectorsSlice`. Optional and backwards-compatible: `ConnectorsPage`'s
   *  existing usage passes nothing and is unaffected. */
  onCreated?: (connector: Connector) => void;
  /** HEL-2275: the caller opens the new connector's sign-in itself, so the toast does not send the person anywhere. */
  signsInHere?: boolean;
}

export function CreateConnectorModal({
  brand,
  onClose,
  onCreated,
  signsInHere,
}: CreateConnectorModalProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();

  // HEL-514 D3: a brand with an OAuth provider signs in through the user's grant: its base URL is pinned and it holds no credential.
  const oauthProvider = brand.oauthProvider;
  const [name, setName] = useState("");
  const [baseUrl, setBaseUrl] = useState(brand.defaultBaseUrl ?? "");
  const [credentialValue, setCredentialValue] = useState(() => {
    const initial = emptyConnectorCredentialFieldValue();
    if (oauthProvider) return { ...initial, authType: "oauth2" as const };
    if (brand.authTypes.includes(initial.authType)) return initial;
    return { ...initial, authType: brand.authTypes[0] as typeof initial.authType };
  });
  const [headerEntries, setHeaderEntries] = useState<KeyValueEntry[]>([]);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // The message ends a form that may have scrolled; taking focus brings it into view.
  const errorRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  // HEL-1717: an api_key header-placed connector's own header name is not reusable as an extra header.
  const reservedName =
    credentialValue.authType === "api_key" && credentialValue.apiKeyPlacement === "header"
      ? credentialValue.apiKeyName
      : undefined;
  const headersInvalid = hasHeaderError(headerEntries, reservedName);
  // HEL-2275: a sign-in connector cannot be created on a server that has no redirect address to give.
  const signsInAtProvider = credentialValue.authType === AUTHORIZATION_CODE;
  const redirect = useRedirectAddress(signsInAtProvider);
  const addressMissing = signsInAtProvider && redirect.status !== "ready";

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    // HEL-827: when this modal is opened from inside another modal's own
    // <form> (e.g. the REST source form's Connector picker), it's rendered
    // via a portal to avoid invalid DOM form-in-form nesting — but React's
    // synthetic event system bubbles by component (React) tree, not DOM
    // tree, so this submit would otherwise still reach the ancestor
    // `<form>`'s own onSubmit handler and fire its validation prematurely
    // (probe: AddSourceModal's "A Connector is required." error appeared
    // immediately on connector creation, before the new Connector was even
    // selected). Stop it here so this modal's submit never leaks to an
    // ancestor form regardless of where it's mounted.
    e.stopPropagation();
    if (name.trim() === "" || baseUrl.trim() === "" || headersInvalid || addressMissing) return;
    const problem = credentialProblem(credentialValue);
    if (problem) {
      setError(problem);
      return;
    }

    setIsSubmitting(true);
    setError(null);

    const config = buildConnectorConfig(brand, credentialValue, normalizeHeaders(headerEntries));
    const result = await dispatch(
      createConnector({
        name: name.trim(),
        kind: brand.kind,
        baseUrl: baseUrl.trim(),
        config,
        // HEL-822 CR6: no-auth allows an explicitly-empty credential; an oauth2 connector holds none (its token is the user's grant).
        credential: credentialOf(credentialValue),
      }),
    );

    setIsSubmitting(false);

    if (createConnector.fulfilled.match(result)) {
      const next = signsInAtProvider && !signsInHere ? " Sign in on the Connectors page." : "";
      pushToast({
        variant: "success",
        message: `Connector "${result.payload.name}" created.${next}`,
      });
      onCreated?.(result.payload);
      onClose();
    } else {
      setError(result.payload ?? "Failed to create connector.");
    }
  }

  return (
    <Modal
      title="Add connector"
      description={
        oauthProvider
          ? `Reads with your connected account; no credential is stored.`
          : "A saved, reusable credentialed host — the credential is entered once and never shown again."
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
            form="create-connector-form"
            className="connectors-page__btn connectors-page__btn--primary"
            disabled={
              isSubmitting ||
              name.trim() === "" ||
              baseUrl.trim() === "" ||
              headersInvalid ||
              addressMissing
            }
          >
            {isSubmitting ? "Creating…" : "Create connector"}
          </button>
        </>
      }
    >
      <form
        id="create-connector-form"
        onSubmit={(e) => void handleSubmit(e)}
        noValidate
        className="create-connector-form"
      >
        <FormField label="Name" htmlFor="create-connector-name">
          <TextField
            id="create-connector-name"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder={isGenericBrand(brand) ? "e.g. Stripe" : `e.g. ${brand.displayName}`}
            autoFocus
          />
        </FormField>
        <FormField label="Base URL" htmlFor="create-connector-base-url">
          <TextField
            id="create-connector-base-url"
            type="url"
            value={baseUrl}
            onChange={(e) => setBaseUrl(e.target.value)}
            placeholder="https://api.example.com"
            readOnly={oauthProvider !== undefined}
          />
        </FormField>
        {!oauthProvider && (
          <>
            <ConnectorCredentialField
              value={credentialValue}
              onChange={setCredentialValue}
              mode="create"
              idPrefix="create-connector"
              authTypes={brand.authTypes}
              redirect={redirect}
            />
            <ConnectorAdvancedSection
              entries={headerEntries}
              onChange={(next) => {
                setHeaderEntries(next);
                setError(null); // a stale server message no longer describes what is on screen
              }}
              reservedName={reservedName}
            />
          </>
        )}
        {error && (
          <div ref={errorRef} tabIndex={-1}>
            <InlineError error={error} />
          </div>
        )}
      </form>
    </Modal>
  );
}
