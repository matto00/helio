// HEL-1907 D8: the REST half of the edit-settings form. Every control reports through `form.set`, which marks it touched; nothing here
// builds a patch. The connector is shown, not editable (it is fixed when the source is created).

import { useEffect, useId } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { fetchConnectors } from "../../connectors/state/connectorsSlice";

import { FormField } from "../../../shared/ui/FormField";
import { Select } from "../../../shared/ui/Select";
import { TextField } from "../../../shared/ui/TextField";
import { Textarea } from "../../../shared/ui/Textarea";
import type { RestSourceKind } from "../editSettings/useRestSourceKind";
import type { EditSourceSettingsForm } from "../editSettings/useEditSourceSettings";
import { EditSourceSettingsSheets } from "./EditSourceSettingsSheets";
import {
  BODIED_METHODS,
  detectTemplateParameterNames,
  HTTP_METHOD_OPTIONS,
} from "../hooks/useRestSourceForm";
import { EMPTY_REST_PAGINATION_STATE } from "../pagination/restPagination";
import type { RestConfigRead } from "../types/sourceConfigEdit";
import type { RestSource } from "../types/dataSource";
import { KeyValueListField } from "./forms/KeyValueListField";
import { RestPaginationField } from "./forms/RestPaginationField";
import { RestReadLimitsField } from "./forms/RestReadLimitsField";
import { TemplateParametersField } from "./forms/TemplateParametersField";

const METHOD_OPTIONS = HTTP_METHOD_OPTIONS.map((m) => ({ value: m, label: m }));

interface EditSourceSettingsRestProps {
  source: RestSource;
  form: EditSourceSettingsForm;
  errors: Record<string, string>;
  /** Which form the connector list says this source gets (`useRestSourceKind`). */
  kind: RestSourceKind;
}

export function EditSourceSettingsRest({
  source,
  form,
  errors,
  kind,
}: EditSourceSettingsRestProps) {
  const { state, set } = form;
  const methodId = useId();
  const stored = source.config as unknown as RestConfigRead;
  // The connector is shown the way the create form shows it (`name (kind)`); the id only while the list loads or when it is not found.
  const dispatch = useAppDispatch();
  const connectors = useAppSelector((s) => s.connectors.items);
  const connectorsStatus = useAppSelector((s) => s.connectors.status);
  useEffect(() => {
    if (connectorsStatus === "idle") void dispatch(fetchConnectors());
  }, [connectorsStatus, dispatch]);
  const connector = connectors.find((c) => c.id === stored.connectorId);
  const connectorLabel = connector
    ? `${connector.name} (${connector.kind})`
    : (stored.connectorId ?? "-");
  const paginationErrors = Object.fromEntries(
    Object.entries(errors)
      .filter(([key]) => key.startsWith("pagination."))
      .map(([key, message]) => [key.slice("pagination.".length), message]),
  );
  const parameterNames = detectTemplateParameterNames([
    state.endpoint,
    ...state.queryParams.map((q) => q.value),
    ...state.headers.map((h) => h.value),
    state.body,
  ]);

  const connectorRow = (
    <div className="edit-source-settings__readonly">
      <span className="edit-source-settings__readonly-label">Connector</span>
      <span className="edit-source-settings__readonly-value">{connectorLabel}</span>
      <span className="edit-source-settings__readonly-hint">Fixed when the source is created.</span>
    </div>
  );
  // HEL-2227 D8: no request control renders until the connector list says whether this is a Sheets source (Save waits in the parent).
  if (kind === "loading")
    return (
      <>
        {connectorRow}
        <p className="edit-source-settings__readonly-hint" role="status">
          Loading the connector details…
        </p>
      </>
    );
  if (kind === "sheets")
    return (
      <>
        {connectorRow}
        <EditSourceSettingsSheets form={form} errors={errors} />
      </>
    );

  return (
    <>
      {connectorRow}

      <FormField label="Endpoint path" htmlFor="edit-source-endpoint">
        <TextField
          id="edit-source-endpoint"
          value={state.endpoint}
          onChange={(e) => set("endpoint", e.target.value)}
          placeholder="/v1/accounts"
          aria-label="Endpoint path"
        />
      </FormField>

      <FormField label="Method" htmlFor={methodId}>
        <Select
          id={methodId}
          value={state.method}
          options={METHOD_OPTIONS}
          onChange={(v) => set("method", v)}
          ariaLabel="Method"
        />
      </FormField>

      <KeyValueListField
        label="Query params"
        entries={state.queryParams}
        onChange={(entries) => set("queryParams", entries)}
      />
      <KeyValueListField
        label="Headers"
        entries={state.headers}
        onChange={(entries) => set("headers", entries)}
      />

      {BODIED_METHODS.has(state.method) && (
        <>
          <FormField label="Body" htmlFor="edit-source-body" optional>
            <Textarea
              id="edit-source-body"
              mono
              rows={4}
              value={state.body}
              onChange={(e) => set("body", e.target.value)}
              aria-label="Body"
            />
          </FormField>
          <FormField label="Content type" htmlFor="edit-source-content-type" optional>
            <TextField
              id="edit-source-content-type"
              value={state.bodyContentType}
              onChange={(e) => set("bodyContentType", e.target.value)}
              placeholder="application/json"
              aria-label="Content type"
            />
          </FormField>
        </>
      )}

      <FormField label="JSON path" htmlFor="edit-source-json-path" optional>
        <TextField
          id="edit-source-json-path"
          value={state.rootSelector}
          onChange={(e) => set("rootSelector", e.target.value)}
          placeholder="e.g. data.items"
          aria-label="JSON path"
        />
      </FormField>

      <RestPaginationField
        state={state.pagination}
        errors={paginationErrors}
        focusRequest={null}
        onStyleChange={(style) =>
          set(
            "pagination",
            style === "" ? EMPTY_REST_PAGINATION_STATE : { ...state.pagination, style },
          )
        }
        onValueChange={(name, value) =>
          set("pagination", {
            ...state.pagination,
            values: { ...state.pagination.values, [name]: value },
          })
        }
      />

      <RestReadLimitsField
        rowCap={state.rowCap}
        maxResponseBytes={state.maxResponseBytes}
        rateLimit={state.rateLimit}
        errors={errors}
        onRowCap={(v) => set("rowCap", v)}
        onMaxResponseBytes={(v) => set("maxResponseBytes", v)}
        onRateLimit={(next) => set("rateLimit", next)}
      />

      <TemplateParametersField
        names={parameterNames}
        values={state.parameters}
        onChange={(name, value) => set("parameters", { ...state.parameters, [name]: value })}
      />
    </>
  );
}
