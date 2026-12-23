// HEL-564: the Google Cloud Storage source form, rendered inside AddSourceModal for the `gcs` brand tile (behind the `gcsSource` flag).
// One object (bucket + object path) read through the user's own service-account key, pasted or read from a .json file. The key is sent
// once, with the request, and cleared from this form as soon as the save settles; the server never returns it. Like the Sheets form this
// one owns its Create button, so the modal withholds its "Preview schema" footer. "Test connection" reads the object's metadata only.

import { useEffect, useRef, useState, type ChangeEvent, type FormEvent } from "react";
import { isAxiosError } from "axios";

import "./GcsSourceForm.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { FormField, Select, TextField, Textarea } from "../../../../shared/ui/index";
import type { SelectOption } from "../../../../shared/ui/index";
import { useToast } from "../../../toasts/hooks/useToast";
import { createGcsSource } from "../../services/dataSourceService";
import { fetchSources, setSelectedSourceId } from "../../state/sourcesSlice";
import type { GcsSourceConfigBody } from "../../types/dataSource";
import { rowCapNoticeToast } from "../../utils/rowCapNoticeToast";
import type { BrandFormProps } from "../brandForms";
import { TestConnectionAffordance } from "../TestConnectionAffordance";

// Cloud Storage bucket names: lowercase letters, digits, dashes, underscores and dots, starting and ending with a letter or digit, 3 to 222
// characters (a name with no dot is at most 63; the server applies the exact rule, this only saves the round trip for an obvious typo).
const BUCKET_PATTERN = /^[a-z0-9][a-z0-9._-]{1,220}[a-z0-9]$/;

const FORMAT_OPTIONS: SelectOption[] = [
  { value: "", label: "Detect from the file extension" },
  { value: "csv", label: "CSV" },
  { value: "json", label: "JSON" },
  { value: "ndjson", label: "NDJSON" },
  { value: "parquet", label: "Parquet" },
];

function failureMessage(err: unknown): string {
  if (isAxiosError(err)) {
    const data = err.response?.data as Record<string, unknown> | undefined;
    if (typeof data?.error === "string" && data.error) return data.error;
    if (typeof data?.message === "string" && data.message) return data.message;
  }
  return "Failed to create source.";
}

export function GcsSourceForm({
  name,
  formId,
  onSubmitStart,
  onNameMissing,
  onCreated,
  onClose,
}: BrandFormProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();

  const [bucket, setBucket] = useState("");
  const [objectKey, setObjectKey] = useState("");
  const [format, setFormat] = useState("");
  const [rowCap, setRowCap] = useState("");
  const [serviceAccountKey, setServiceAccountKey] = useState("");
  const keyFileRef = useRef<HTMLInputElement>(null);
  const errorRef = useRef<HTMLParagraphElement>(null);

  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [bucketError, setBucketError] = useState<string | null>(null);
  const [objectKeyError, setObjectKeyError] = useState<string | null>(null);
  const [keyError, setKeyError] = useState<string | null>(null);
  // The source exists but its first read failed: the form does not offer Create a second time.
  const [unread, setUnread] = useState<string | null>(null);

  // The Create button is disabled while saving, which drops focus to the page; a refusal moves it to the announced message instead.
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  async function handleKeyFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (!file) return;
    setServiceAccountKey(await file.text());
    setKeyError(null);
  }

  function clearKey() {
    setServiceAccountKey("");
    if (keyFileRef.current) keyFileRef.current.value = "";
  }

  /** One message at a time, the first field that needs fixing. True when the fields are fit to send. */
  function validateFields(): boolean {
    const badBucket = !BUCKET_PATTERN.test(bucket.trim());
    const badKey = objectKey.trim() === "";
    const noKey = serviceAccountKey.trim() === "";
    setBucketError(badBucket ? "Enter the bucket's name, e.g. my-company-data." : null);
    setObjectKeyError(
      !badBucket && badKey ? "Enter the object path, e.g. exports/orders.csv." : null,
    );
    setKeyError(
      !badBucket && !badKey && noKey ? "Paste the service account key, or choose its file." : null,
    );
    return !(badBucket || badKey || noKey);
  }

  function buildConfig(): GcsSourceConfigBody {
    const cap = Number(rowCap);
    return {
      bucket: bucket.trim(),
      objectKey: objectKey.trim(),
      serviceAccountKey,
      ...(format ? { format: format as GcsSourceConfigBody["format"] } : {}),
      ...(rowCap.trim() && Number.isInteger(cap) && cap > 0 ? { rowCap: cap } : {}),
    };
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // A submit from a portalled dialog bubbles up to this form: only its own submit counts.
    if (event.target !== event.currentTarget) return;
    if (creating || unread) return;
    onSubmitStart?.();
    setError(null);
    if (!name.trim()) {
      onNameMissing("Name is required.");
      return;
    }
    if (!validateFields()) return;

    setCreating(true);
    try {
      const { source, fetchError, rowCapNotice } = await createGcsSource(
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
      setError(failureMessage(err));
    } finally {
      // The key is write-only: it leaves this form whether the save worked or not.
      clearKey();
      setCreating(false);
    }
  }

  if (unread) {
    return (
      <div role="group" aria-label="Source created, not yet read" className="gcs-source-form">
        <InlineError
          error={`Created, but the object could not be read yet: ${unread}`}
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

  return (
    <form id={formId} className="gcs-source-form" noValidate onSubmit={handleSubmit}>
      <FormField label="Bucket" htmlFor="gcs-bucket" error={bucketError} errorId="gcs-bucket-error">
        <TextField
          id="gcs-bucket"
          value={bucket}
          aria-invalid={bucketError ? true : undefined}
          aria-describedby={bucketError ? "gcs-bucket-error" : undefined}
          onChange={(e) => {
            setBucket(e.target.value);
            setBucketError(null);
          }}
          placeholder="my-company-data"
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Object path"
        htmlFor="gcs-object"
        error={objectKeyError}
        errorId="gcs-object-error"
        hint="One file in the bucket, e.g. exports/orders.csv."
      >
        <TextField
          id="gcs-object"
          value={objectKey}
          aria-invalid={objectKeyError ? true : undefined}
          aria-describedby={objectKeyError ? "gcs-object-error" : undefined}
          onChange={(e) => {
            setObjectKey(e.target.value);
            setObjectKeyError(null);
          }}
          placeholder="exports/orders.csv"
          autoComplete="off"
        />
      </FormField>
      <FormField label="Format (optional)" htmlFor="gcs-format">
        <Select id="gcs-format" value={format} options={FORMAT_OPTIONS} onChange={setFormat} />
      </FormField>
      <FormField
        label="Row cap (optional)"
        htmlFor="gcs-row-cap"
        hint="The most rows a run reads. Left empty, the server's limit applies."
      >
        <TextField
          id="gcs-row-cap"
          type="number"
          min={1}
          value={rowCap}
          onChange={(e) => setRowCap(e.target.value)}
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Service account key (JSON)"
        htmlFor="gcs-key"
        error={keyError}
        errorId="gcs-key-error"
        hint="Grant the service account read access to this bucket (Storage Object Viewer). The key is stored encrypted and is never shown again. Helio requests the read-only scope and uses only this key."
      >
        <Textarea
          id="gcs-key"
          mono
          value={serviceAccountKey}
          aria-invalid={keyError ? true : undefined}
          aria-describedby={keyError ? "gcs-key-error" : undefined}
          onChange={(e) => {
            setServiceAccountKey(e.target.value);
            setKeyError(null);
          }}
          placeholder="Paste the key file's contents, or choose the file below"
          rows={4}
          autoComplete="off"
          spellCheck={false}
        />
        <input
          ref={keyFileRef}
          type="file"
          aria-label="Service account key file"
          className="add-source-modal__input"
          accept=".json,application/json"
          onChange={(e) => void handleKeyFile(e)}
        />
      </FormField>
      {error && (
        <p ref={errorRef} tabIndex={-1} className="add-source-modal__error" role="alert">
          {error}
        </p>
      )}
      <div className="add-source-modal__actions">
        <button type="button" className="add-source-modal__btn" onClick={onClose}>
          Cancel
        </button>
        <TestConnectionAffordance
          type="gcs"
          buildConfig={buildConfig}
          validate={validateFields}
          disabled={creating}
        />
        <button
          type="submit"
          className="add-source-modal__btn add-source-modal__btn--primary"
          disabled={creating}
        >
          {creating ? "Creating…" : "Create source"}
        </button>
      </div>
    </form>
  );
}
