// HEL-827 design.md Decision 1: Connector picker for the REST source form.
// Lists existing Connectors (connectorsSlice) and offers "Create new
// Connector", launching CreateConnectorModal inline (modal-over-modal — see
// design.md Decision 1) and selecting the returned Connector via its
// `onCreated` callback (design.md Decision 1 / tasks 2.2).

import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";

import { useAppDispatch, useAppSelector } from "../../../../hooks/reduxHooks";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { Select } from "../../../../shared/ui/Select";
import { EmptyState } from "../../../../shared/ui/EmptyState";
import { fetchConnectors } from "../../../connectors/state/connectorsSlice";
import { CreateConnectorModal } from "../../../connectors/ui/CreateConnectorModal";
import type { Connector } from "../../../connectors/types/connector";
import {
  FALLBACK_CONNECTOR_BRANDS,
  type ConnectorBrand,
} from "../../../connectors/connectorBrands";
import { brandOfConnector, isGenericBrand } from "../../../connectors/brandOfConnector";
import "./ConnectorSelectField.css";
import { Plug } from "lucide-react";

const CREATE_NEW_VALUE = "__create_new__";

// HEL-845 design.md Decision 5: the guarantee against binding a REST source to a
// mismatched-kind Connector lives server-side (SourceService.createRest / RestApiConnectorDriver
// .resolveConnector) — this filter is an affordance only, keeping the user out of a known-bad
// state before they can enter it. It enforces nothing on its own.
const REST_API_KIND = "rest_api";

interface ConnectorSelectFieldProps {
  /** HEL-514 D3: the brand whose connectors are listed and created. Required: a caller names its brand, never inherits one. */
  brand: ConnectorBrand;
  /** The brand list the connector -> brand derivation reads; defaults to the built-in list. */
  brands?: readonly ConnectorBrand[];
  connector: Connector | null;
  onChange: (connector: Connector | null) => void;
  /** A connector id is selected (restored after a round trip) but the list that resolves it is still loading. */
  loadingSelection?: boolean;
  /** Opt-in (the Sheets form): a failed list load shows the failure with a Retry in place of the empty state, which would say
   *  "No ... Connector exists yet" about a list that was never read. Left off, the picker is exactly what it always was. */
  retryOnFailure?: boolean;
}

export function ConnectorSelectField({
  brand,
  brands,
  connector,
  onChange,
  loadingSelection,
  retryOnFailure,
}: ConnectorSelectFieldProps) {
  const dispatch = useAppDispatch();
  const connectors = useAppSelector((state) => state.connectors.items);
  const status = useAppSelector((state) => state.connectors.status);
  const [createOpen, setCreateOpen] = useState(false);
  const rootRef = useRef<HTMLDivElement>(null);
  const [retrying, setRetrying] = useState(false);
  const refocus = useRef(false);
  const showFailure = Boolean(retryOnFailure) && (status === "failed" || retrying);

  function retry() {
    if (retrying) return;
    // Focus is on Retry now; the button is disabled while the fetch is in flight and gone if it succeeds, so remember to put focus back.
    refocus.current = rootRef.current?.contains(document.activeElement) ?? false;
    setRetrying(true);
    void dispatch(fetchConnectors()).then(() => setRetrying(false));
  }

  // After a Retry settles: the failure banner stays (focus back on Retry) or the picker appears (focus on it).
  useEffect(() => {
    if (retrying || !refocus.current) return;
    refocus.current = false;
    // Measured here, after the commit that removed Retry: only a focus that was lost is put back, never one the user moved elsewhere.
    const active = document.activeElement;
    if (active && active !== document.body) return;
    const target = showFailure
      ? rootRef.current?.querySelector<HTMLElement>(".inline-error__retry")
      : // The picker, or the empty state's create button when the loaded list has no connector of this brand.
        (rootRef.current?.querySelector<HTMLElement>("[role='combobox']") ??
        rootRef.current?.querySelector<HTMLElement>("button"));
    target?.focus();
  }, [retrying, showFailure]);

  useEffect(() => {
    if (status === "idle") {
      void dispatch(fetchConnectors());
    }
  }, [status, dispatch]);

  // HEL-514 D2: filter by the DERIVED brand, so a connector stored before brands existed still lists under its own brand
  // (an OAuth Sheets connector under Sheets, not under REST API).
  const brandList = brands ?? FALLBACK_CONNECTOR_BRANDS;
  // HEL-2216 D7a: a connector that signs in through OAuth is offered only under a brand that takes OAuth. While a brand's feature is off the
  // server's list lacks it, and such a connector would otherwise fall back to generic REST, where picking it is refused server-side.
  const brandConnectors = connectors.filter(
    (c) =>
      c.kind === brand.kind &&
      brandOfConnector(c, brandList).id === brand.id &&
      (c.config.authType !== "oauth2" || brand.authTypes.includes("oauth2")),
  );
  // "REST" for the generic REST brand (its long-standing wording), the brand's own name otherwise.
  const noun = isGenericBrand(brand) && brand.kind === REST_API_KIND ? "REST" : brand.displayName;

  const options = [
    // The kind is shown for the generic brand only: under a named brand every row has that brand's kind, so it says nothing.
    ...brandConnectors.map((c) => ({
      value: c.id,
      label: isGenericBrand(brand) ? `${c.name} (${c.kind})` : c.name,
    })),
    { value: CREATE_NEW_VALUE, label: "+ Create new Connector" },
  ];

  function handleSelect(value: string) {
    if (value === CREATE_NEW_VALUE) {
      setCreateOpen(true);
      return;
    }
    const selected = brandConnectors.find((c) => c.id === value) ?? null;
    onChange(selected);
  }

  // Decision 5: an empty filtered list (no rest_api Connector exists yet) gets an explanatory
  // empty state rather than a bare control offering only "+ Create new Connector" — the
  // distinguishing test is that the explanation text is present, not merely that the option
  // list excludes non-matching kinds.
  const showEmptyState = status !== "loading" && !loadingSelection && brandConnectors.length === 0;

  return (
    <div ref={rootRef} className="connector-select-field">
      <span className="connector-select-field__label">Connector</span>
      {showFailure ? (
        <InlineError
          error="Your connectors could not be loaded."
          variant="banner"
          onRetry={retry}
          retrying={retrying}
        />
      ) : showEmptyState ? (
        <EmptyState
          variant="sidebar"
          icon={<Plug />}
          title={`No ${noun} Connector yet`}
          description={`No ${noun} Connector exists yet. Create one to authenticate this source's requests.`}
          cta={{ label: "+ Create new Connector", onClick: () => setCreateOpen(true) }}
        />
      ) : (
        <>
          <Select
            value={connector?.id ?? ""}
            options={options}
            onChange={handleSelect}
            placeholder="Select a Connector…"
            ariaLabel="Connector"
          />
          {connector && brand.oauthProvider ? (
            <p className="connector-select-field__note">
              Requests use <strong>{connector.name}</strong> and read with your {brand.displayName}{" "}
              account, once you connect it; there is no credential to enter here.
            </p>
          ) : connector ? (
            <p className="connector-select-field__note">
              Requests use <strong>{connector.name}</strong> ({connector.kind}) — its saved
              credential is applied automatically; there is no separate auth field here.
            </p>
          ) : loadingSelection ? (
            <p className="connector-select-field__note">Loading your selected connector…</p>
          ) : (
            <p className="connector-select-field__note">
              A Connector must be selected before this source can be tested or saved.
            </p>
          )}
        </>
      )}
      {createOpen &&
        // Portalled to <body>, not rendered inline: ConnectorSelectField
        // lives inside AddSourceModal's own `<form>` (the configure step),
        // and CreateConnectorModal renders its own `<form>` — nesting a
        // `<form>` inside a `<form>` is invalid HTML and silently breaks
        // submit semantics (React DOM validation warning, verified via a
        // minimal probe: rendering inline produced "validateDOMNesting(...):
        // <form> cannot appear as a descendant of <form>"). Portalling out of
        // the ancestor `<form>` avoids the nesting without changing
        // CreateConnectorModal itself, matching design.md Decision 1's
        // modal-over-modal handling.
        createPortal(
          <CreateConnectorModal
            brand={brand}
            onClose={() => setCreateOpen(false)}
            onCreated={(created) => onChange(created)}
          />,
          document.body,
        )}
    </div>
  );
}
