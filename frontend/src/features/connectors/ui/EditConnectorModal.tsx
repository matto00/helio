// HEL-824 task 4.5: edit flow for non-secret fields (name/baseUrl) only.
// The credential field shows a masked placeholder + "Replace credential"
// action here — never the real or an empty-implying value (spec "Credential
// never reappears after creation"). "Replace credential" is hidden for a
// no-auth Connector (design.md Risks note — there is nothing to replace).
// HEL-2274: a base URL on another origin asks for the credential again, and
// only what changed in this form is sent.

import { useState, type FormEvent } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { useToast } from "../../toasts/hooks/useToast";
import { FormField, Modal, TextField } from "../../../shared/ui/index";
import { InlineError } from "../../../shared/chrome/InlineError";
import {
  fetchConnectors,
  rotateConnectorCredential,
  updateConnector,
} from "../state/connectorsSlice";
import type { KeyValueEntry } from "../../sources/hooks/useRestSourceForm";
import { AUTHORIZATION_CODE, authorizationCodeFieldsOf } from "../authorizationCode";
import { CLIENT_CREDENTIALS, clientCredentialsFieldsOf } from "../clientCredentials";
import { AuthorizationCodeInputs } from "./AuthorizationCodeInputs";
import { ConnectorSignInSection } from "./ConnectorSignInSection";
import {
  hasHeaderError,
  headerEntriesFromConfig,
  normalizeHeaders,
  reservedHeaderName,
  sameHeaders,
} from "../connectorHeaders";
import { isAnotherOrigin } from "../connectorOrigin";
import { useAskedCredential } from "../hooks/useAskedCredential";
import { useRedirectAddress } from "../hooks/useRedirectAddress";
import { EditConnectorCredential } from "./EditConnectorCredential";
import { RedirectAddressField } from "./RedirectAddressField";
import { RedirectAddressPending } from "./RedirectAddressPending";
import type { Connector, UpdateConnectorRequest } from "../types/connector";
import { ChangeSignInModal } from "./ChangeSignInModal";
import { ClientCredentialsInputs } from "./ClientCredentialsInputs";
import { ConnectorAdvancedSection } from "./ConnectorAdvancedSection";
// The Add connector form's field stack (`.create-connector-form`): the edit form is spaced the same way.
import "./CreateConnectorModal.css";
import "./ConnectorAddress.css";
import { RotateCredentialModal } from "./RotateCredentialModal";

interface EditConnectorModalProps {
  connector: Connector;
  /** A name typed before a sign-in and not saved. */
  initialName?: string;
  onClose: () => void;
}

export function EditConnectorModal({
  connector: opened,
  initialName,
  onClose,
}: EditConnectorModalProps) {
  const dispatch = useAppDispatch();
  // The stored connector as it is now: a save from this dialog, or a fetch, can change it.
  const connector =
    useAppSelector((state) => state.connectors.items.find((c) => c.id === opened.id)) ?? opened;
  const { push: pushToast } = useToast();

  const [name, setName] = useState(initialName ?? opened.name);
  const [baseUrl, setBaseUrl] = useState(opened.baseUrl);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [rotating, setRotating] = useState(false);
  // A base URL the server refused although the form did not ask for the credential.
  const [refusedUrl, setRefusedUrl] = useState<string | null>(null);
  // What the form's fields were last in step with. A field still equal to it is never sent, so a
  // form opened before someone else's change cannot undo it.
  const [baseline, setBaseline] = useState(opened);

  const authType = connector.config.authType;
  // HEL-504: an oauth2 connector reads with its owner's Google grant, so it has no credential to rotate.
  const canRotate = authType !== "none" && authType !== "oauth2";
  // HEL-595, HEL-2275: the sign-in settings and the base URL's host change only together with the client secret.
  const signsInAtProvider = authType === AUTHORIZATION_CODE;
  const signsIn = authType === CLIENT_CREDENTIALS || signsInAtProvider;
  const redirect = useRedirectAddress(signsInAtProvider);
  const notSetUp = redirect.status === "unavailable";

  const typedName = name.trim();
  const typedUrl = baseUrl.trim();
  const nameChanged = typedName !== baseline.name && typedName !== connector.name;
  const urlChanged = typedUrl !== baseline.baseUrl && typedUrl !== connector.baseUrl;
  const moves = urlChanged && isAnotherOrigin(connector.baseUrl, typedUrl);
  const pendingMove = moves && connector.pending;
  const {
    asks: asksCredential,
    credential,
    setCredential,
  } = useAskedCredential({
    storedUrl: connector.baseUrl,
    typedUrl,
    moves,
    eligible: canRotate && !connector.pending && !signsIn,
  });
  // HEL-595: this type needs both its addresses named with the secret, so the move is made in "Change sign-in settings".
  const signInMove = moves && signsIn && !connector.pending;

  // HEL-1717 D6: headers are sent only when they changed (compared normalised), so a rename never rewrites the stored config and a
  // legacy row holding a now-reserved header can still be renamed. A row error blocks Save only for an edit that changes the headers.
  const [headerEntries, setHeaderEntries] = useState<KeyValueEntry[]>(() =>
    headerEntriesFromConfig(opened.config),
  );
  const differsFrom = (other: Connector) =>
    !sameHeaders(
      normalizeHeaders(headerEntries),
      normalizeHeaders(headerEntriesFromConfig(other.config)),
    );
  const headersChanged = differsFrom(baseline) && differsFrom(connector);
  const reservedName = reservedHeaderName(connector.config);
  const headersBlocked = headersChanged && hasHeaderError(headerEntries, reservedName);
  const saveBlocked =
    typedName === "" ||
    typedUrl === "" ||
    headersBlocked ||
    pendingMove ||
    signInMove ||
    (asksCredential && credential.trim() === "");

  function changeBaseUrl(value: string) {
    setBaseUrl(value);
    setError(null);
  }

  function saved(result: Connector) {
    pushToast({ variant: "success", message: `Connector "${result.name}" updated.` });
    onClose();
  }

  /** PATCHes what changed; `null` means it failed and the message is on screen. */
  async function patch(request: UpdateConnectorRequest): Promise<Connector | null> {
    if (Object.keys(request).length === 0) return connector;
    const result = await dispatch(updateConnector({ id: connector.id, request }));
    if (updateConnector.fulfilled.match(result)) {
      // Only the fields this request sent are now in step; the others keep what the form opened with.
      const { name: sentName, baseUrl: sentUrl, config: sentConfig } = request;
      setBaseline((previous) => ({
        ...previous,
        ...(sentName === undefined ? {} : { name: result.payload.name }),
        ...(sentUrl === undefined ? {} : { baseUrl: result.payload.baseUrl }),
        ...(sentConfig === undefined ? {} : { config: result.payload.config }),
      }));
      return result.payload;
    }
    setError(result.payload ?? "Failed to update connector.");
    const status = result.meta.status;
    if (request.baseUrl !== undefined && canRotate && (status === 400 || status === 409)) {
      setRefusedUrl(request.baseUrl);
    }
    return null;
  }

  /** After a `409`: the stored address as it is now is shown, and sent next. What was typed stays. Returns what to tell the person
   *  when the address is not the one the form showed, else `null`. */
  async function readAgain(): Promise<string | null> {
    const result = await dispatch(fetchConnectors());
    if (!fetchConnectors.fulfilled.match(result)) return null;
    const fresh = result.payload.find((c) => c.id === opened.id);
    if (fresh === undefined) return null;
    const shown = baseline.baseUrl;
    setBaseUrl((typed) => (typed === shown ? fresh.baseUrl : typed));
    setBaseline((previous) => ({ ...previous, baseUrl: fresh.baseUrl }));
    return fresh.baseUrl === shown
      ? null
      : `This connector's address changed to ${fresh.baseUrl}. Check it, then try again.`;
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (saveBlocked) return;

    setIsSubmitting(true);
    setError(null);
    const request: UpdateConnectorRequest = {};
    if (nameChanged) request.name = typedName;
    if (urlChanged && !asksCredential) request.baseUrl = typedUrl;
    if (headersChanged) {
      // Keep the auth shape and every other stored key; `implicit` is server-owned and never sent.
      const { implicit: _serverOwned, ...kept } = connector.config;
      request.config = { ...kept, defaultHeaders: normalizeHeaders(headerEntries) };
    }
    let result = await patch(request);
    // The new address goes only together with the credential entered for it.
    if (result !== null && asksCredential) {
      const moved = await dispatch(
        rotateConnectorCredential({
          id: connector.id,
          // `baseline`, not the store: the address this form showed, whatever has been read since.
          request: { credential, baseUrl: typedUrl, expectedBaseUrl: baseline.baseUrl },
        }),
      );
      if (rotateConnectorCredential.fulfilled.match(moved)) {
        result = moved.payload;
      } else {
        const changed = moved.meta.status === 409 ? await readAgain() : null;
        setError(changed ?? moved.payload ?? "Failed to update connector.");
        result = null;
      }
    }
    setIsSubmitting(false);
    if (result !== null) saved(result);
  }

  if (rotating && signsIn) {
    return (
      <ChangeSignInModal
        connector={connector}
        // An address typed here carries over; an untouched field shows the stored one.
        initialBaseUrl={urlChanged ? typedUrl : connector.baseUrl}
        onSaved={(saved) => {
          setBaseUrl(saved.baseUrl);
          setBaseline((previous) => ({ ...previous, baseUrl: saved.baseUrl }));
        }}
        onClose={() => setRotating(false)}
      />
    );
  }
  if (rotating) {
    return (
      <RotateCredentialModal
        connector={connector}
        shownBaseUrl={baseline.baseUrl}
        onConflict={readAgain}
        baseUrl={refusedUrl === typedUrl && urlChanged ? typedUrl : undefined}
        onClose={() => {
          setRotating(false);
          setError(null);
        }}
      />
    );
  }

  return (
    <Modal
      title={`Edit ${connector.name}`}
      open
      onClose={onClose}
      footer={
        <>
          <button type="button" className="connectors-page__btn" onClick={onClose}>
            Cancel
          </button>
          <button
            type="submit"
            form="edit-connector-form"
            className="connectors-page__btn connectors-page__btn--primary"
            disabled={isSubmitting || saveBlocked}
          >
            {isSubmitting ? "Saving…" : "Save changes"}
          </button>
        </>
      }
    >
      <form
        id="edit-connector-form"
        className="create-connector-form edit-connector-form"
        onSubmit={(e) => void handleSubmit(e)}
        noValidate
      >
        <FormField label="Name" htmlFor="edit-connector-name">
          <TextField
            id="edit-connector-name"
            value={name}
            onChange={(e) => setName(e.target.value)}
            autoFocus
          />
        </FormField>
        <FormField
          label="Base URL"
          htmlFor="edit-connector-base-url"
          hint={
            signInMove
              ? "Another host needs the client secret again: use Change sign-in settings."
              : undefined
          }
          errorId="edit-connector-base-url-error"
          error={
            pendingMove
              ? "This connector is waiting for its credential, so it cannot move to another address. Delete it and create another."
              : null
          }
        >
          <TextField
            id="edit-connector-base-url"
            type="url"
            value={baseUrl}
            onChange={(e) => changeBaseUrl(e.target.value)}
            aria-invalid={pendingMove || undefined}
            aria-describedby={pendingMove ? "edit-connector-base-url-error" : undefined}
          />
        </FormField>
        {signsInAtProvider && !connector.pending && (
          <ConnectorSignInSection
            // A changed setting ends the sign-in: the section reads the state again.
            key={JSON.stringify([connector.baseUrl, connector.config.authorizationCode])}
            connector={connector}
            unsavedName={nameChanged && typedName !== "" ? typedName : null}
            notSetUp={notSetUp}
          />
        )}
        {signsInAtProvider &&
          (redirect.status === "ready" ? (
            <RedirectAddressField address={redirect.address} idPrefix="edit-connector" />
          ) : // Said once: the sign-in section, shown for every other Connector, says it.
          notSetUp && !connector.pending ? null : (
            <RedirectAddressPending redirect={redirect} />
          ))}
        {signsInAtProvider && (
          <AuthorizationCodeInputs
            value={authorizationCodeFieldsOf(connector)}
            onChange={() => undefined}
            idPrefix="edit-connector"
            readOnly
          />
        )}
        {authType === CLIENT_CREDENTIALS && (
          <ClientCredentialsInputs
            value={clientCredentialsFieldsOf(connector)}
            onChange={() => undefined}
            idPrefix="edit-connector"
            readOnly
          />
        )}
        <EditConnectorCredential
          connector={connector}
          typedUrl={typedUrl}
          asks={asksCredential}
          credential={credential}
          onCredentialChange={setCredential}
          canRotate={canRotate}
          signsIn={signsIn}
          onReplace={() => setRotating(true)}
        />
        <ConnectorAdvancedSection
          entries={headerEntries}
          onChange={(next) => {
            setHeaderEntries(next);
            setError(null); // a stale server message no longer describes what is on screen
          }}
          reservedName={reservedName}
        />
        <InlineError error={error} />
      </form>
    </Modal>
  );
}
