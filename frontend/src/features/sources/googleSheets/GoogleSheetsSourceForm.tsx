// HEL-514 D5/D6: the Google Sheets source form. A Sheets source is a REST source on an oauth2 connector, created with
// `config.parameters {spreadsheetId, tab, range}` (the backend derives the request); there is no preview step, because the REST
// preview does not normalise Sheets parameters. The form owns its Create button.
//
// When the source exists but its first read failed, the form does NOT offer Create again: it shows the server's text as is and
// offers Reconnect (a revoked grant still reads `connected`, and the status route is the only thing trusted about the grant).

import { useEffect, useRef, useState, type FormEvent } from "react";
import { useLocation } from "react-router-dom";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { FormField, TextField } from "../../../shared/ui/index";
import { InlineError } from "../../../shared/chrome/InlineError";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { useFeature } from "../../featureFlags/useFeature";
import { useToast } from "../../toasts/hooks/useToast";
import { createRestSource } from "../services/dataSourceService";
import { fetchSources, setSelectedSourceId } from "../state/sourcesSlice";
import { rowCapNoticeToast } from "../utils/rowCapNoticeToast";
import { ConnectorSelectField } from "../ui/forms/ConnectorSelectField";
import "../ui/AddSourceModal.css";
import "./GoogleSheetsGrantPanel.css";
import { GoogleSheetsGrantPanel } from "./GoogleSheetsGrantPanel";
import {
  saveCreatedSourceRecord,
  saveValuesRecord,
  type SheetsFormValues,
} from "./googleSheetsReturnState";
import { parseSpreadsheetId } from "./parseSpreadsheetId";
import { useGoogleSheetsGrant } from "./useGoogleSheetsGrant";

export interface GoogleSheetsSourceFormProps {
  /** The Google Sheets brand: what the connector picker lists and creates. */
  brand: ConnectorBrand;
  brands?: readonly ConnectorBrand[];
  /** The source name, owned by the modal's name field. */
  name: string;
  /** The id of this form's `<form>`: the modal's name field names it in its `form` attribute, so Enter there submits this form. */
  formId: string;
  /** Called when a submit starts, so the modal can drop a message it showed for an earlier one. */
  onSubmitStart?: () => void;
  /** Called when Create is pressed with no name; the modal flags its own field. */
  onNameMissing: (message: string) => void;
  /** Values restored after the Google round trip (applied once, at mount). */
  initial?: (Partial<Omit<SheetsFormValues, "name">> & { dataset?: string }) | null;
  /** The Add source step sits inside another modal (create pipeline, add root); saved so the return can say that modal is not restored. */
  nested?: boolean;
  /** Called with the new source's id once it exists (also after a read failure: the source exists). */
  onCreated: (sourceId: string) => void;
  onClose: () => void;
}

interface CreatedUnread {
  id: string;
  name: string;
  fetchError: string;
}

export function GoogleSheetsSourceForm({
  brand,
  brands,
  name,
  formId,
  onSubmitStart,
  onNameMissing,
  initial,
  nested,
  onCreated,
  onClose,
}: GoogleSheetsSourceFormProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const location = useLocation();
  const connectors = useAppSelector((state) => state.connectors.items);
  const grant = useGoogleSheetsGrant();
  // HEL-2216 D7: the grant step is shown only while the backend's answer for this user is on.
  const sheetsOn = useFeature("googleSheets");

  // The selection is kept by id: a restored id resolves once the connector list has loaded.
  const [connectorId, setConnectorId] = useState<string | null>(initial?.connectorId ?? null);
  const connector = connectors.find((c) => c.id === connectorId) ?? null;
  // A restored id (after the Google round trip) is set before the list that resolves it has loaded: until then the connector is not
  // missing, it is not here yet, so Create waits instead of claiming otherwise.
  const listStatus = useAppSelector((state) => state.connectors.status);
  const resolving =
    connectorId !== null && !connector && (listStatus === "idle" || listStatus === "loading");
  const [spreadsheet, setSpreadsheet] = useState(initial?.spreadsheet ?? "");
  const [tab, setTab] = useState(initial?.tab ?? "");
  const [range, setRange] = useState(initial?.range ?? "");
  const [spreadsheetError, setSpreadsheetError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  // A submit found no connector. The message is derived from the connector's state, so it goes when a Retry resolves one or the user
  // picks one, and says the right thing if the list failed (a saved id the list could not resolve is not the same as a missing one).
  const [connectorChecked, setConnectorChecked] = useState(false);
  const [creating, setCreating] = useState(false);
  const [unread, setUnread] = useState<CreatedUnread | null>(null);
  const [tabError, setTabError] = useState<string | null>(null);
  const [rangeError, setRangeError] = useState<string | null>(null);
  const unreadRef = useRef<HTMLDivElement>(null);
  // Set again on every mount, so a StrictMode mount, unmount, mount ends true; false only once the form is really gone.
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  // The whole form is replaced by the read-failure state: move focus into it, or it falls to <body> and a keyboard user is lost.
  useEffect(() => {
    if (unread) unreadRef.current?.focus();
  }, [unread]);

  const userId = useAppSelector((state) => state.auth.currentUser?.id ?? null);
  const returnPath = `${location.pathname}${location.search}`;

  function connect() {
    void grant.connect(() => {
      // The record names its user; without a signed-in user there is nothing safe to keep.
      if (userId === null) return;
      if (unread) {
        saveCreatedSourceRecord(userId, returnPath, { id: unread.id, name: unread.name });
      } else {
        saveValuesRecord(
          userId,
          returnPath,
          brand.id,
          {
            name: name.trim(),
            // The chosen id, not the resolved connector: the list may still be loading (or have failed), and the id is only dropped
            // once a loaded list shows it is gone.
            connectorId: listStatus === "succeeded" ? (connector?.id ?? null) : connectorId,
            spreadsheet,
            tab,
            range,
          },
          Date.now(),
          nested === true,
        );
      }
    });
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // React bubbles a submit from a portalled modal (Add connector, inline setup) up to this form: only this form's own submit counts.
    if (event.target !== event.currentTarget) return;
    // Enter must do what the button does: nothing while a create is in flight, once the source exists, or with no grant.
    if (creating || unread || resolving || grant.status !== "connected") return;
    onSubmitStart?.();
    setError(null);
    setConnectorChecked(false);
    if (!name.trim()) {
      onNameMissing("Name is required.");
      return;
    }
    const spreadsheetId = parseSpreadsheetId(spreadsheet);
    if (!spreadsheetId) {
      setSpreadsheetError("Enter a spreadsheet ID or a Google Sheets link.");
      return;
    }
    setSpreadsheetError(null);
    if (!connector) {
      setConnectorChecked(true);
      return;
    }
    const tabMissing = !tab.trim();
    const rangeMissing = !range.trim();
    setTabError(tabMissing ? "Tab is required." : null);
    setRangeError(rangeMissing ? "Range is required." : null);
    if (tabMissing || rangeMissing) return;

    setCreating(true);
    try {
      const { source, fetchError, rowCapNotice } = await createRestSource(name.trim(), {
        connectorId: connector.id,
        parameters: { spreadsheetId, tab: tab.trim(), range: range.trim() },
      });
      void dispatch(fetchSources());
      // HEL-2225: the server's row-limit advisory, kept until dismissed; it outlives this form either way.
      const rowCapToast = rowCapNoticeToast(rowCapNotice);
      if (!mounted.current) {
        // The user picked another tile or closed the modal while this ran: the source exists, so say so where they are now. No
        // onClose (it would close a modal they are typing in, or a reopened one), no onCreated (the host would advance under a user
        // who moved on) and no selection (it would change the page behind them); the source list is refreshed above.
        pushToast(
          fetchError
            ? {
                variant: "warning",
                message: `Created "${source.name}", but the sheet could not be read yet: ${fetchError}`,
              }
            : { variant: "success", message: `Data source "${source.name}" created.` },
        );
        if (rowCapToast) pushToast(rowCapToast);
        return;
      }
      dispatch(setSelectedSourceId(source.id));
      if (fetchError) {
        // The source exists: show why it could not be read, offer Reconnect, and never offer Create a second time.
        setUnread({ id: source.id, name: source.name, fetchError });
        onCreated(source.id);
        void grant.refresh();
      } else {
        pushToast({ variant: "success", message: `Data source "${source.name}" created.` });
        if (rowCapToast) pushToast(rowCapToast);
        onCreated(source.id);
        onClose();
      }
    } catch {
      if (mounted.current) setError("Failed to create source.");
      else pushToast({ variant: "error", message: "Failed to create source." });
    } finally {
      setCreating(false);
    }
  }

  const connectorMessage =
    connectorChecked && !connector && !resolving
      ? connectorId !== null && listStatus === "failed"
        ? "Your connectors could not be loaded. Use Retry in the Connector field, then try again."
        : "A Connector is required."
      : null;

  if (unread) {
    return (
      <div
        ref={unreadRef}
        tabIndex={-1}
        role="group"
        aria-label="Source created, not yet read"
        className="add-source-modal__form google-sheets-unread"
      >
        <InlineError
          error={`Created, but the sheet could not be read yet: ${unread.fetchError}`}
          variant="banner"
        />
        {sheetsOn && <GoogleSheetsGrantPanel grant={grant} onConnect={connect} showReconnect />}
        <div className="add-source-modal__actions">
          <button
            type="button"
            className="add-source-modal__btn add-source-modal__btn--primary"
            onClick={onClose}
          >
            Close
          </button>
        </div>
      </div>
    );
  }

  return (
    <form id={formId} className="add-source-modal__form" noValidate onSubmit={handleSubmit}>
      <ConnectorSelectField
        brand={brand}
        brands={brands}
        connector={connector}
        loadingSelection={resolving}
        onChange={(selected) => setConnectorId(selected?.id ?? null)}
      />
      <FormField
        label="Spreadsheet"
        htmlFor="source-sheets-spreadsheet"
        error={spreadsheetError}
        errorId="source-sheets-spreadsheet-error"
        hint="Paste the sheet's link or its ID."
      >
        <TextField
          id="source-sheets-spreadsheet"
          value={spreadsheet}
          aria-invalid={spreadsheetError ? true : undefined}
          aria-describedby={spreadsheetError ? "source-sheets-spreadsheet-error" : undefined}
          onChange={(e) => {
            setSpreadsheet(e.target.value);
            setSpreadsheetError(null);
          }}
          placeholder="https://docs.google.com/spreadsheets/d/…"
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Tab"
        htmlFor="source-sheets-tab"
        error={tabError}
        errorId="source-sheets-tab-error"
      >
        <TextField
          id="source-sheets-tab"
          value={tab}
          aria-invalid={tabError ? true : undefined}
          aria-describedby={tabError ? "source-sheets-tab-error" : undefined}
          onChange={(e) => {
            setTab(e.target.value);
            setTabError(null);
          }}
          placeholder="e.g. Sheet1"
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Range"
        htmlFor="source-sheets-range"
        hint="The first row names the columns. Up to 1,000 rows are read."
        error={rangeError}
        errorId="source-sheets-range-error"
      >
        <TextField
          id="source-sheets-range"
          value={range}
          aria-invalid={rangeError ? true : undefined}
          aria-describedby={rangeError ? "source-sheets-range-error" : undefined}
          onChange={(e) => {
            setRange(e.target.value);
            setRangeError(null);
          }}
          placeholder="e.g. A1:D100"
          autoComplete="off"
        />
      </FormField>
      {sheetsOn && <GoogleSheetsGrantPanel grant={grant} onConnect={connect} />}
      <InlineError error={error ?? connectorMessage} />
      <div className="add-source-modal__actions">
        <button type="button" className="add-source-modal__btn" onClick={onClose}>
          Cancel
        </button>
        <button
          type="submit"
          className="add-source-modal__btn add-source-modal__btn--primary"
          disabled={creating || resolving || grant.status !== "connected"}
        >
          {creating ? "Creating…" : "Create source"}
        </button>
      </div>
    </form>
  );
}
