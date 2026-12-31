// HEL-1907 D8: the SQL half of the edit-settings form: the query, the row cap and (HEL-1864) the TLS verification setting are editable;
// the connection (dialect, host, port, database, user, password) is fixed when the source is created and is shown, never as an input.

import type { ReactNode } from "react";

import { FormField } from "../../../shared/ui/FormField";
import { Textarea } from "../../../shared/ui/Textarea";
import { Toggle } from "../../../shared/ui/Toggle";
import { SqlTlsWarning } from "./SqlTlsWarning";
import type { EditSourceSettingsForm } from "../editSettings/useEditSourceSettings";
import type { SqlSource } from "../types/dataSource";
import { IntegerField } from "./forms/RestReadLimitsField";
import { SqlSyncFields } from "./sql/SqlSyncFields";
import { SQL_SYNC_TEXT } from "../types/sqlSync";

interface EditSourceSettingsSqlProps {
  source: SqlSource;
  form: EditSourceSettingsForm;
  errors: Record<string, string>;
  /** HEL-2279: the question about stored rows a changed query raises. */
  storedRowsChoice?: ReactNode;
}

export function EditSourceSettingsSql({
  source,
  form,
  errors,
  storedRowsChoice,
}: EditSourceSettingsSqlProps) {
  const { state, set } = form;
  const { dialect, host, port, database, user, cursorColumn } = source.config;
  const columns = source.inferredSchema.map((field) => field.name);
  // The stored column stays choosable when the list no longer holds it.
  if (cursorColumn && !columns.includes(cursorColumn)) columns.push(cursorColumn);
  return (
    <>
      <div className="edit-source-settings__readonly">
        <span className="edit-source-settings__readonly-label">Connection</span>
        <dl className="edit-source-settings__connection">
          {(
            [
              ["Dialect", dialect],
              ["Host", host],
              ["Port", port],
              ["Database", database],
              ["User", user],
            ] as const
          ).map(([label, value]) => (
            <div key={label} className="edit-source-settings__connection-row">
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
        <span className="edit-source-settings__readonly-hint">
          Fixed when the source is created. The password is never shown or changed here.
        </span>
      </div>

      <FormField
        label="Query"
        htmlFor="edit-source-query"
        error={errors.query}
        errorId="edit-source-query-error"
      >
        <Textarea
          id="edit-source-query"
          mono
          rows={6}
          value={state.query}
          onChange={(e) => set("query", e.target.value)}
          aria-label="Query"
          aria-invalid={errors.query ? true : undefined}
          aria-describedby={errors.query ? "edit-source-query-error" : undefined}
        />
      </FormField>
      {storedRowsChoice}

      <SqlSyncFields
        idPrefix="edit-source"
        dialect={dialect}
        mode={state.syncMode}
        onMode={(mode) => set("syncMode", mode)}
        column={state.cursorColumn}
        onColumn={(column) => set("cursorColumn", column)}
        columns={columns}
        columnsUnknownText={SQL_SYNC_TEXT.columnsUnknownSaved}
        columnError={errors.cursorColumn}
      />

      <div className="edit-source-settings__tls">
        <Toggle
          id="edit-source-verify-tls"
          label="Verify TLS certificate (recommended)"
          checked={state.tlsMode === "verify"}
          onChange={(on) => set("tlsMode", on ? "verify" : "insecure")}
        />
        {state.tlsMode === "insecure" ? <SqlTlsWarning /> : null}
      </div>

      <IntegerField
        label="Row cap"
        value={state.rowCap}
        placeholder="1000"
        hint={
          // A run that reads only new rows takes at most what the store keeps.
          state.syncMode === "incremental"
            ? SQL_SYNC_TEXT.rowCapHint
            : "Most rows a run reads from this source (1 to 25000). Leave empty for the default."
        }
        error={errors.rowCap}
        onChange={(v) => set("rowCap", v)}
      />
    </>
  );
}
