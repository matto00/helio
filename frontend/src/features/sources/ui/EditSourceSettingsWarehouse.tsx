// HEL-2321: the BigQuery and Snowflake half of the edit-settings form: the query (or table), Snowflake's database and schema, and the row
// cap. What decides who pays and where the stored key is used is shown, never as an input.

import { FormField, Textarea, TextField } from "../../../shared/ui/index";
import { readsTable, type WarehouseSource } from "../editSettings/editWarehouseSettings";
import type { EditSourceSettingsForm } from "../editSettings/useEditSourceSettings";
import { IntegerField } from "./forms/RestReadLimitsField";

interface EditSourceSettingsWarehouseProps {
  source: WarehouseSource;
  form: EditSourceSettingsForm;
  errors: Record<string, string>;
}

function fixedRows(source: WarehouseSource): Array<[string, string]> {
  if (source.type === "snowflake") {
    const { account, user, warehouse, role, keyFingerprint } = source.config;
    return [
      ["Account", account],
      ["User", user],
      ["Warehouse", warehouse],
      ["Role", role],
      ["Key fingerprint", keyFingerprint],
    ];
  }
  const { projectId, dataset, location, clientEmail } = source.config;
  return [
    ["Project ID", projectId],
    ...(dataset ? ([["Dataset", dataset]] as Array<[string, string]>) : []),
    ...(location ? ([["Location", location]] as Array<[string, string]>) : []),
    ["Service account", clientEmail],
  ];
}

export function EditSourceSettingsWarehouse({
  source,
  form,
  errors,
}: EditSourceSettingsWarehouseProps) {
  const { state, set } = form;
  const table = readsTable(source);

  const optionalText = (key: "database" | "schema", label: string) => (
    <FormField label={label} htmlFor={`edit-source-${key}`} optional>
      <TextField
        id={`edit-source-${key}`}
        aria-label={label}
        value={state[key]}
        onChange={(e) => set(key, e.target.value)}
        autoComplete="off"
        spellCheck={false}
      />
    </FormField>
  );

  return (
    <>
      <div className="edit-source-settings__readonly">
        <span className="edit-source-settings__readonly-label">
          {source.type === "snowflake" ? "Connection and key" : "Project and key"}
        </span>
        <dl className="edit-source-settings__connection">
          {fixedRows(source).map(([label, value]) => (
            <div key={label} className="edit-source-settings__connection-row">
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
        <span className="edit-source-settings__readonly-hint">
          Fixed when the source is created, because they decide where the stored key is used and who
          pays. To change one, create a new source.
        </span>
      </div>

      {source.type === "snowflake" && (
        <>
          {optionalText("database", "Database")}
          {optionalText("schema", "Schema")}
        </>
      )}

      {table ? (
        <FormField
          label="Table"
          htmlFor="edit-source-table"
          error={errors.table}
          errorId="edit-source-table-error"
        >
          <TextField
            id="edit-source-table"
            aria-label="Table"
            value={state.table}
            onChange={(e) => set("table", e.target.value)}
            aria-invalid={errors.table ? true : undefined}
            aria-describedby={errors.table ? "edit-source-table-error" : undefined}
            autoComplete="off"
            spellCheck={false}
          />
        </FormField>
      ) : (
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
            spellCheck={false}
          />
        </FormField>
      )}
      <span className="edit-source-settings__readonly-hint">
        {table
          ? "Another table is read from the same dataset with the stored key."
          : "Another query reads whatever the stored key can read."}
      </span>

      <IntegerField
        label="Row cap"
        value={state.rowCap}
        placeholder="1000"
        hint="Most rows a run reads from this source (1 to 25000). Leave empty for the default."
        error={errors.rowCap}
        onChange={(v) => set("rowCap", v)}
      />
    </>
  );
}
