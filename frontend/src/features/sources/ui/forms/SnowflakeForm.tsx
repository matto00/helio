// HEL-542: the Snowflake source form, rendered inside AddSourceModal for the `snowflake` brand tile (behind the `snowflakeSource` flag). One
// read-only query, signed in with a key pair (pasted or read from a file). The private key is sent with each request and cleared from this form as
// soon as a save settles; the server never returns it. Reads cost the user credits, so the form says when, next to the query. Like the S3 form
// this one owns its Create button, so the modal withholds its "Preview schema" footer.

import { useEffect, useRef, useState, type ChangeEvent, type FormEvent } from "react";

import "./SnowflakeForm.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { DataGrid, FormField, TextField, Textarea } from "../../../../shared/ui/index";
import type { ColumnDef } from "../../../../shared/ui/index";
import { useToast } from "../../../toasts/hooks/useToast";
import { createSnowflakeSource, inferSnowflakeSource } from "../../services/dataSourceService";
import { fetchSources, setSelectedSourceId } from "../../state/sourcesSlice";
import type { InferredField, SnowflakeSourceConfigBody } from "../../types/dataSource";
import { rowCapNoticeToast } from "../../utils/rowCapNoticeToast";
import type { BrandFormProps } from "../brandForms";
import { TestConnectionAffordance } from "../TestConnectionAffordance";

export const SNOWFLAKE_COST_NOTE =
  "Helio runs your query on your Snowflake warehouse and uses your credits, at least one minute each time the warehouse starts. " +
  "That happens on every pipeline run, scheduled runs included, and when you, or someone who can edit a pipeline that uses this source, asks for a sample or preview of it. " +
  "Opening or editing a pipeline does not read it. " +
  "Create source and Infer schema can start the warehouse too. " +
  "Testing the connection does not start a warehouse.";

const FIELD_COLUMNS: ColumnDef[] = [
  { key: "name", header: "Field name" },
  { key: "dataType", header: "Type" },
  { key: "nullable", header: "Nullable", render: (_row, value) => (value ? "yes" : "no") },
];

type FieldName = "account" | "user" | "privateKey" | "warehouse" | "role" | "query" | "rowCap";
type FieldErrors = Partial<Record<FieldName, string>>;

/** Checked in this order; the server checks the shape of each value. */
const REQUIRED: readonly (readonly [FieldName, string])[] = [
  ["account", "Enter the account identifier."],
  ["user", "Enter the user's name."],
  ["privateKey", "Paste the private key or choose its file."],
  ["warehouse", "Enter the warehouse's name."],
  ["role", "Enter the role's name."],
  ["query", "Enter the query to read."],
];

const MAX_ROW_CAP = 25000;

/** Empty, or a whole number the server accepts. */
function rowCapAccepted(typed: string): boolean {
  const text = typed.trim();
  return text === "" || (/^\d+$/.test(text) && Number(text) >= 1 && Number(text) <= MAX_ROW_CAP);
}

const EMPTY = {
  account: "",
  user: "",
  warehouse: "",
  role: "",
  database: "",
  schema: "",
  query: "",
  rowCap: "",
};

export function SnowflakeForm({
  name,
  formId,
  onSubmitStart,
  onNameMissing,
  onCreated,
  onClose,
}: BrandFormProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();

  const [values, setValues] = useState(EMPTY);
  const [privateKey, setPrivateKey] = useState("");
  const keyFileRef = useRef<HTMLInputElement>(null);
  const errorRef = useRef<HTMLParagraphElement>(null);

  const [creating, setCreating] = useState(false);
  const [inferring, setInferring] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [fields, setFields] = useState<InferredField[] | null>(null);
  // The source exists but its first read failed: the form does not offer Create a second time.
  const [unread, setUnread] = useState<string | null>(null);

  // The buttons are disabled while a request runs, which drops focus to the page; a refusal moves it to the announced message instead.
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  function change(field: keyof typeof EMPTY, value: string) {
    setValues((prev) => ({ ...prev, [field]: value }));
    setErrors((prev) => ({ ...prev, [field]: undefined }));
    setFields(null);
  }

  function changeKey(value: string) {
    setPrivateKey(value);
    setErrors((prev) => ({ ...prev, privateKey: undefined }));
  }

  async function handleKeyFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (file) changeKey(await file.text());
  }

  /** Drops the key: the text and the chosen file, so the input shows no file and choosing the same one fires `change`. */
  function clearKey() {
    setPrivateKey("");
    if (keyFileRef.current) keyFileRef.current.value = "";
  }

  /** One message at a time, the first field that needs fixing. True when the fields are fit to send. */
  function validateFields(): boolean {
    const current = { ...values, privateKey };
    const missing = REQUIRED.find(([field]) => current[field].trim() === "");
    let next: FieldErrors = missing ? { [missing[0]]: missing[1] } : {};
    if (!missing && !rowCapAccepted(values.rowCap)) {
      next = { rowCap: `Enter a whole number from 1 to ${MAX_ROW_CAP}, or leave it empty.` };
    }
    setErrors(next);
    return Object.keys(next).length === 0;
  }

  function buildConfig(): SnowflakeSourceConfigBody {
    const rowCap = values.rowCap.trim();
    const database = values.database.trim();
    const schema = values.schema.trim();
    return {
      account: values.account.trim(),
      user: values.user.trim(),
      warehouse: values.warehouse.trim(),
      role: values.role.trim(),
      ...(database ? { database } : {}),
      ...(schema ? { schema } : {}),
      query: values.query,
      ...(rowCap ? { rowCap: Number(rowCap) } : {}),
      privateKey,
    };
  }

  async function handleInfer() {
    setError(null);
    setFields(null);
    if (!validateFields()) return;
    setInferring(true);
    try {
      setFields(await inferSnowflakeSource(buildConfig()));
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to read from Snowflake."));
    } finally {
      setInferring(false);
    }
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // A submit from a portalled dialog bubbles up to this form: only its own submit counts.
    if (event.target !== event.currentTarget) return;
    if (creating || inferring || unread) return;
    onSubmitStart?.();
    setError(null);
    if (!name.trim()) {
      onNameMissing("Name is required.");
      return;
    }
    if (!validateFields()) return;

    setCreating(true);
    try {
      const { source, fetchError, rowCapNotice } = await createSnowflakeSource(
        name.trim(),
        buildConfig(),
      );
      void dispatch(fetchSources());
      dispatch(setSelectedSourceId(source.id));
      if (fetchError) {
        setUnread(fetchError);
        onCreated(source.id);
      } else {
        pushToast({ variant: "success", message: `Data source "${source.name}" created.` });
        const notice = rowCapNoticeToast(rowCapNotice);
        if (notice) pushToast(notice);
        onCreated(source.id);
        onClose();
      }
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to create source."));
    } finally {
      // The key is write-only: it leaves this form whether the save worked or not.
      clearKey();
      setCreating(false);
    }
  }

  if (unread) {
    return (
      <div role="group" aria-label="Source created, not yet read" className="snowflake-form">
        <InlineError
          error={`Created, but the query could not be read yet: ${unread}`}
          variant="banner"
        />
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

  const text = (
    field: Exclude<keyof typeof EMPTY, "query">,
    label: string,
    options: { placeholder?: string; hint?: string; inputMode?: "numeric" } = {},
  ) => {
    const id = `snowflake-${field}`;
    const fieldError = errors[field as FieldName];
    return (
      <FormField
        label={label}
        htmlFor={id}
        error={fieldError}
        errorId={`${id}-error`}
        hint={options.hint}
        hintId={`${id}-hint`}
      >
        <TextField
          id={id}
          inputMode={options.inputMode}
          value={values[field]}
          aria-invalid={fieldError ? true : undefined}
          aria-describedby={fieldError ? `${id}-error` : options.hint ? `${id}-hint` : undefined}
          onChange={(e) => change(field, e.target.value)}
          placeholder={options.placeholder}
          autoComplete="off"
          spellCheck={false}
        />
      </FormField>
    );
  };

  const busy = creating || inferring;

  return (
    <form id={formId} className="snowflake-form" noValidate onSubmit={handleSubmit}>
      {text("account", "Account identifier", {
        placeholder: "myorg-account123",
        hint: "Not a URL: the identifier alone.",
      })}
      {text("user", "User", { hint: "A service user that holds only a read role." })}
      <FormField
        label="Private key"
        htmlFor="snowflake-key"
        error={errors.privateKey}
        errorId="snowflake-key-error"
        hint="An unencrypted PKCS#8 RSA key. It is stored encrypted and is never shown again."
        hintId="snowflake-key-hint"
      >
        <Textarea
          id="snowflake-key"
          mono
          value={privateKey}
          aria-invalid={errors.privateKey ? true : undefined}
          aria-describedby={errors.privateKey ? "snowflake-key-error" : "snowflake-key-hint"}
          onChange={(e) => changeKey(e.target.value)}
          placeholder="Paste the key, or choose its file below"
          rows={4}
          autoComplete="off"
          spellCheck={false}
        />
        <input
          ref={keyFileRef}
          type="file"
          aria-label="Private key file"
          className="add-source-modal__input"
          accept=".p8,.pem,.key"
          onChange={(e) => void handleKeyFile(e)}
        />
      </FormField>
      {text("warehouse", "Warehouse", {
        hint: "Type names as Snowflake shows them, usually in capitals.",
      })}
      {text("role", "Role")}
      {text("database", "Database (optional)")}
      {text("schema", "Schema (optional)")}
      <FormField
        label="Query"
        htmlFor="snowflake-query"
        error={errors.query}
        errorId="snowflake-query-error"
      >
        <Textarea
          id="snowflake-query"
          mono
          value={values.query}
          aria-invalid={errors.query ? true : undefined}
          aria-describedby={`${errors.query ? "snowflake-query-error " : ""}snowflake-cost`}
          onChange={(e) => change("query", e.target.value)}
          placeholder="SELECT * FROM MY_DB.PUBLIC.ORDERS"
          rows={4}
          spellCheck={false}
        />
        {/* Its own line under the query, not the field's `hint`, which an error would replace. */}
        <p id="snowflake-cost" className="ui-form-field__hint">
          {SNOWFLAKE_COST_NOTE}
        </p>
      </FormField>
      {text("rowCap", "Row cap (optional)", {
        // Text, not a number input: that reports what it cannot parse as empty, which would drop it unseen.
        inputMode: "numeric",
        hint: "The most rows a run reads. Left empty, the server's limit applies.",
      })}
      {error && (
        <p ref={errorRef} tabIndex={-1} className="add-source-modal__error" role="alert">
          {error}
        </p>
      )}
      {fields !== null && fields.length > 0 && (
        <div>
          <p className="add-source-modal__preview-hint">
            {fields.length} field{fields.length !== 1 ? "s" : ""} inferred:
          </p>
          <DataGrid
            variant="preview"
            rows={fields as unknown as Record<string, unknown>[]}
            columns={FIELD_COLUMNS}
          />
        </div>
      )}
      {fields !== null && fields.length === 0 && (
        <p className="add-source-modal__empty">Snowflake reported no columns.</p>
      )}
      <div className="add-source-modal__actions add-source-modal__wrap snowflake-form__actions">
        <button type="button" className="add-source-modal__btn" onClick={onClose}>
          Cancel
        </button>
        <button
          type="button"
          className="add-source-modal__btn add-source-modal__btn--secondary"
          onClick={() => void handleInfer()}
          disabled={busy}
        >
          {inferring ? "Reading…" : "Infer schema"}
        </button>
        <TestConnectionAffordance
          type="snowflake"
          buildConfig={buildConfig}
          validate={validateFields}
          disabled={busy}
        />
        <button
          type="submit"
          className="add-source-modal__btn add-source-modal__btn--primary"
          disabled={busy}
        >
          {creating ? "Creating…" : "Create source"}
        </button>
      </div>
    </form>
  );
}
