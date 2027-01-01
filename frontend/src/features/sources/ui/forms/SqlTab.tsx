import { useState } from "react";

import "./SqlTab.css";
import { DataGrid, TextField, Textarea, Toggle } from "../../../../shared/ui/index";
import type { ColumnDef } from "../../../../shared/ui/index";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { inferSqlSource } from "../../state/sourcesSlice";
import type { InferredField } from "../../types/dataSource";
import type { SqlSourceConfig } from "../../services/dataSourceService";
import { TestConnectionAffordance } from "../TestConnectionAffordance";
import { SqlTlsWarning } from "../SqlTlsWarning";
import { SqlSyncFields } from "../sql/SqlSyncFields";
import { SQL_SYNC_TEXT, type SqlSyncMode } from "../../types/sqlSync";

const INFERRED_FIELD_COLUMNS: ColumnDef[] = [
  { key: "name", header: "Field name" },
  { key: "dataType", header: "Type" },
  { key: "nullable", header: "Nullable", render: (_row, value) => (value ? "yes" : "no") },
];

type Dialect = "postgresql" | "mysql";

const DEFAULT_PORTS: Record<Dialect, number> = {
  postgresql: 5432,
  mysql: 3306,
};

interface SqlTabProps {
  /** Called when schema has been inferred and the user wants to save the source. */
  onSave: (name: string, config: SqlSourceConfig, inferredFields: InferredField[]) => void;
  isSaving: boolean;
  name: string;
}

export function SqlTab({ onSave, isSaving, name }: SqlTabProps) {
  const dispatch = useAppDispatch();

  const [dialect, setDialect] = useState<Dialect>("postgresql");
  const [host, setHost] = useState("");
  const [port, setPort] = useState<number>(DEFAULT_PORTS.postgresql);
  const [database, setDatabase] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [query, setQuery] = useState("");
  // HEL-1864: verification is on by default; turning it off is the owner-only opt-out and shows the warning.
  const [verifyTls, setVerifyTls] = useState(true);

  const [isTesting, setIsTesting] = useState(false);
  const [testError, setTestError] = useState<string | null>(null);
  const [inferredFields, setInferredFields] = useState<InferredField[] | null>(null);
  // HEL-2279: which rows a run reads. The column is picked from the inferred ones, so inferring asks without either.
  const [syncMode, setSyncMode] = useState<SqlSyncMode>("replace");
  const [cursorColumn, setCursorColumn] = useState("");
  const [columnError, setColumnError] = useState<string | null>(null);
  const columns = (inferredFields ?? []).map((field) => field.name);
  const chosenColumn = columns.includes(cursorColumn) ? cursorColumn : "";

  function handleDialectChange(next: Dialect) {
    setDialect(next);
    setPort(DEFAULT_PORTS[next]);
  }

  function buildConfig(): SqlSourceConfig {
    // tlsMode is ALWAYS sent, so infer, the connection test and create all honour the control.
    return {
      dialect,
      host,
      port,
      database,
      user: username,
      password,
      query,
      tlsMode: verifyTls ? "verify" : "insecure",
    };
  }

  async function handleTestConnection() {
    setIsTesting(true);
    setTestError(null);
    setInferredFields(null);

    const result = await dispatch(inferSqlSource(buildConfig()));

    if (inferSqlSource.fulfilled.match(result)) {
      setInferredFields(result.payload);
    } else {
      const msg =
        typeof result.payload === "string"
          ? result.payload
          : "Failed to connect to the database. Check your settings and try again.";
      setTestError(msg);
    }

    setIsTesting(false);
  }

  function handleSave() {
    if (syncMode !== "incremental") {
      onSave(name, buildConfig(), inferredFields ?? []);
      return;
    }
    if (chosenColumn === "") {
      setColumnError(SQL_SYNC_TEXT.columnMissing);
      return;
    }
    onSave(name, { ...buildConfig(), syncMode, cursorColumn: chosenColumn }, inferredFields ?? []);
  }

  return (
    <div className="sql-tab">
      <div className="add-source-modal__field">
        <span className="add-source-modal__label">Dialect</span>
        <div className="add-source-modal__type-toggle" role="group" aria-label="Database dialect">
          <button
            type="button"
            className={
              dialect === "postgresql"
                ? "add-source-modal__type-btn add-source-modal__type-btn--active"
                : "add-source-modal__type-btn"
            }
            onClick={() => handleDialectChange("postgresql")}
          >
            PostgreSQL
          </button>
          <button
            type="button"
            className={
              dialect === "mysql"
                ? "add-source-modal__type-btn add-source-modal__type-btn--active"
                : "add-source-modal__type-btn"
            }
            onClick={() => handleDialectChange("mysql")}
          >
            MySQL
          </button>
        </div>
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-host">
          Host
        </label>
        <TextField
          id="sql-host"
          type="text"
          value={host}
          onChange={(e) => setHost(e.target.value)}
          placeholder="localhost"
        />
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-port">
          Port
        </label>
        <TextField
          id="sql-port"
          type="number"
          value={port}
          onChange={(e) => setPort(Number(e.target.value))}
        />
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-database">
          Database
        </label>
        <TextField
          id="sql-database"
          type="text"
          value={database}
          onChange={(e) => setDatabase(e.target.value)}
          placeholder="my_database"
        />
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-username">
          Username
        </label>
        <TextField
          id="sql-username"
          aria-describedby="sql-role-hint"
          type="text"
          value={username}
          onChange={(e) => setUsername(e.target.value)}
          placeholder="db_user"
        />
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-password">
          Password
        </label>
        <TextField
          id="sql-password"
          aria-describedby="sql-role-hint"
          type="password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
        />
      </div>

      <div className="add-source-modal__field">
        <Toggle
          id="sql-verify-tls"
          label="Verify TLS certificate (recommended)"
          checked={verifyTls}
          onChange={setVerifyTls}
        />
        {verifyTls ? null : <SqlTlsWarning />}
        {/* HEL-2034: the role note belongs to the connection-security group, so it sits one group gap below the toggle
            or the warning; its aria-describedby relation to Username and Password is unchanged. */}
        <p className="add-source-modal__hint" id="sql-role-hint">
          Connect with a dedicated read-only database role: SELECT grants only, not a superuser, and
          no file-writing or server-program privileges. See docs/sql-source-roles.md in the Helio
          repository for the exact grants.
        </p>
      </div>

      <div className="add-source-modal__field">
        <label className="add-source-modal__label" htmlFor="sql-query">
          Query
        </label>
        <Textarea
          id="sql-query"
          mono
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          // Reading only new rows refuses a LIMIT, so the example then has none.
          placeholder={
            syncMode === "incremental"
              ? "SELECT * FROM my_table"
              : "SELECT * FROM my_table LIMIT 100"
          }
          rows={4}
        />
      </div>

      <SqlSyncFields
        idPrefix="sql"
        dialect={dialect}
        mode={syncMode}
        onMode={(mode) => {
          setSyncMode(mode);
          setColumnError(null);
        }}
        column={chosenColumn}
        onColumn={(column) => {
          setCursorColumn(column);
          setColumnError(null);
        }}
        columns={columns}
        columnError={columnError}
      />

      <div className="add-source-modal__actions add-source-modal__actions--between">
        <div className="sql-tab__actions-group">
          <button
            type="button"
            className="add-source-modal__btn add-source-modal__btn--secondary"
            onClick={() => void handleTestConnection()}
            disabled={isTesting || isSaving}
          >
            {isTesting ? "Testing…" : "Infer schema"}
          </button>

          <TestConnectionAffordance type="sql" buildConfig={buildConfig} />
        </div>

        <button
          type="button"
          className="add-source-modal__btn add-source-modal__btn--primary"
          onClick={handleSave}
          disabled={isSaving || isTesting || inferredFields === null}
        >
          {isSaving ? "Creating…" : "Create source"}
        </button>
      </div>

      {testError && (
        <p className="add-source-modal__error" role="alert">
          {testError}
        </p>
      )}

      {inferredFields !== null && inferredFields.length > 0 && (
        <div className="sql-tab__schema-preview">
          <p className="add-source-modal__preview-hint">
            Connection successful — {inferredFields.length} field
            {inferredFields.length !== 1 ? "s" : ""} inferred:
          </p>
          <DataGrid
            variant="preview"
            rows={inferredFields as unknown as Record<string, unknown>[]}
            columns={INFERRED_FIELD_COLUMNS}
          />
        </div>
      )}

      {inferredFields !== null && inferredFields.length === 0 && (
        <p className="add-source-modal__empty">Connection succeeded but no fields were detected.</p>
      )}
    </div>
  );
}
