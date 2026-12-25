// HEL-568: the Amazon S3 source form, rendered inside AddSourceModal for the `s3` brand tile (behind the `s3Source` flag). One object, or
// every object under a prefix or matching a pattern (HEL-583), in one region, read through the user's own access key id and secret. Both
// are sent once, with the request, and cleared from this form as soon as the save settles; the server never returns either. Like the Sheets
// form this one owns its Create button, so the modal withholds its "Preview schema" footer. "Test connection" reads object metadata only.

import { useEffect, useRef, useState, type FormEvent } from "react";

import "./S3SourceForm.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { FormField, Select, TextField } from "../../../../shared/ui/index";
import { useToast } from "../../../toasts/hooks/useToast";
import { createS3Source } from "../../services/dataSourceService";
import { fetchSources, setSelectedSourceId } from "../../state/sourcesSlice";
import type { S3SourceConfigBody } from "../../types/dataSource";
import { rowCapNoticeToast } from "../../utils/rowCapNoticeToast";
import type { BrandFormProps } from "../brandForms";
import { TestConnectionAffordance } from "../TestConnectionAffordance";
import { FORMAT_OPTIONS } from "./objectFormatOptions";
import {
  ObjectPathFields,
  fileChoiceConfig,
  missingPathMessage,
  type FilesToRead,
  type ReadWhich,
} from "./ObjectPathFields";

// S3 bucket names: lowercase letters, digits, dots and hyphens, starting and ending with a letter or digit, 3 to 63 characters. The server
// applies the exact rule; this only saves the round trip for an obvious typo. Regions look like `us-east-1` or `eu-central-2`.
const BUCKET_PATTERN = /^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$/;
const REGION_PATTERN = /^[a-z0-9-]{1,32}$/;

interface FieldErrors {
  bucket?: string;
  objectKey?: string;
  region?: string;
  endpoint?: string;
  accessKeyId?: string;
  secretAccessKey?: string;
}

export function S3SourceForm({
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
  const [filesToRead, setFilesToRead] = useState<FilesToRead>("");
  const [readWhich, setReadWhich] = useState<ReadWhich>("");
  const [region, setRegion] = useState("");
  const [endpoint, setEndpoint] = useState("");
  const [format, setFormat] = useState("");
  const [rowCap, setRowCap] = useState("");
  const [accessKeyId, setAccessKeyId] = useState("");
  const [secretAccessKey, setSecretAccessKey] = useState("");
  const errorRef = useRef<HTMLParagraphElement>(null);

  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [errors, setErrors] = useState<FieldErrors>({});
  // The source exists but its first read failed: the form does not offer Create a second time.
  const [unread, setUnread] = useState<string | null>(null);

  // The Create button is disabled while saving, which drops focus to the page; a refusal moves it to the announced message instead.
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  function clearKeys() {
    setAccessKeyId("");
    setSecretAccessKey("");
  }

  function clearError(field: keyof FieldErrors) {
    setErrors((prev) => ({ ...prev, [field]: undefined }));
  }

  /** One message at a time, the first field that needs fixing. True when the fields are fit to send. */
  function validateFields(): boolean {
    let next: FieldErrors = {};
    if (!BUCKET_PATTERN.test(bucket.trim())) {
      next = { bucket: "Enter the bucket's name, e.g. my-company-data." };
    } else if (objectKey.trim() === "") {
      next = { objectKey: missingPathMessage(filesToRead) };
    } else if (!REGION_PATTERN.test(region.trim())) {
      next = { region: "Enter the bucket's region, e.g. us-east-1." };
    } else if (endpoint.trim() !== "" && !/^https:\/\/\S+$/i.test(endpoint.trim())) {
      next = { endpoint: "The endpoint must be an https address, e.g. https://minio.example.com." };
    } else if (accessKeyId.trim() === "") {
      next = { accessKeyId: "Enter the access key ID." };
    } else if (secretAccessKey.trim() === "") {
      next = { secretAccessKey: "Enter the secret access key." };
    }
    setErrors(next);
    return Object.keys(next).length === 0;
  }

  function buildConfig(): S3SourceConfigBody {
    const cap = Number(rowCap);
    return {
      bucket: bucket.trim(),
      objectKey: objectKey.trim(),
      ...fileChoiceConfig(filesToRead, readWhich),
      region: region.trim(),
      ...(endpoint.trim() ? { endpoint: endpoint.trim() } : {}),
      accessKeyId: accessKeyId.trim(),
      secretAccessKey: secretAccessKey.trim(),
      ...(format ? { format: format as S3SourceConfigBody["format"] } : {}),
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
      const { source, fetchError, rowCapNotice } = await createS3Source(name.trim(), buildConfig());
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
      // The keys are write-only: they leave this form whether the save worked or not.
      clearKeys();
      setCreating(false);
    }
  }

  if (unread) {
    return (
      <div role="group" aria-label="Source created, not yet read" className="s3-source-form">
        <InlineError
          error={`Created, but the ${filesToRead ? "files" : "object"} could not be read yet: ${unread}`}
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
    <form id={formId} className="s3-source-form" noValidate onSubmit={handleSubmit}>
      <FormField label="Bucket" htmlFor="s3-bucket" error={errors.bucket} errorId="s3-bucket-error">
        <TextField
          id="s3-bucket"
          value={bucket}
          aria-invalid={errors.bucket ? true : undefined}
          aria-describedby={errors.bucket ? "s3-bucket-error" : undefined}
          onChange={(e) => {
            setBucket(e.target.value);
            clearError("bucket");
          }}
          placeholder="my-company-data"
          autoComplete="off"
        />
      </FormField>
      <ObjectPathFields
        idPrefix="s3"
        filesToRead={filesToRead}
        onFilesToReadChange={(value) => {
          setFilesToRead(value);
          clearError("objectKey");
        }}
        readWhich={readWhich}
        onReadWhichChange={setReadWhich}
        objectKey={objectKey}
        onObjectKeyChange={(value) => {
          setObjectKey(value);
          clearError("objectKey");
        }}
        error={errors.objectKey}
        listPermission="s3:ListBucket"
        format={format}
      />
      <FormField label="Region" htmlFor="s3-region" error={errors.region} errorId="s3-region-error">
        <TextField
          id="s3-region"
          value={region}
          aria-invalid={errors.region ? true : undefined}
          aria-describedby={errors.region ? "s3-region-error" : undefined}
          onChange={(e) => {
            setRegion(e.target.value);
            clearError("region");
          }}
          placeholder="us-east-1"
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Endpoint (optional)"
        htmlFor="s3-endpoint"
        error={errors.endpoint}
        errorId="s3-endpoint-error"
        hint="Only for an S3-compatible service (https). Left empty, Amazon's own address for the region is used."
      >
        <TextField
          id="s3-endpoint"
          value={endpoint}
          aria-invalid={errors.endpoint ? true : undefined}
          aria-describedby={errors.endpoint ? "s3-endpoint-error" : undefined}
          onChange={(e) => {
            setEndpoint(e.target.value);
            clearError("endpoint");
          }}
          placeholder="https://minio.example.com"
          autoComplete="off"
        />
      </FormField>
      <FormField label="Format (optional)" htmlFor="s3-format">
        <Select id="s3-format" value={format} options={FORMAT_OPTIONS} onChange={setFormat} />
      </FormField>
      <FormField
        label="Row cap (optional)"
        htmlFor="s3-row-cap"
        hint="The most rows a run reads. Left empty, the server's limit applies."
      >
        <TextField
          id="s3-row-cap"
          type="number"
          min={1}
          value={rowCap}
          onChange={(e) => setRowCap(e.target.value)}
          autoComplete="off"
        />
      </FormField>
      <FormField
        label="Access key ID"
        htmlFor="s3-key-id"
        error={errors.accessKeyId}
        errorId="s3-key-id-error"
        hint="Give the key read access to this bucket (s3:GetObject). Helio uses only this key; the key is stored encrypted and is never shown again."
      >
        <TextField
          id="s3-key-id"
          value={accessKeyId}
          aria-invalid={errors.accessKeyId ? true : undefined}
          aria-describedby={errors.accessKeyId ? "s3-key-id-error" : undefined}
          onChange={(e) => {
            setAccessKeyId(e.target.value);
            clearError("accessKeyId");
          }}
          autoComplete="off"
          spellCheck={false}
        />
      </FormField>
      <FormField
        label="Secret access key"
        htmlFor="s3-secret"
        error={errors.secretAccessKey}
        errorId="s3-secret-error"
      >
        <TextField
          id="s3-secret"
          type="password"
          value={secretAccessKey}
          aria-invalid={errors.secretAccessKey ? true : undefined}
          aria-describedby={errors.secretAccessKey ? "s3-secret-error" : undefined}
          onChange={(e) => {
            setSecretAccessKey(e.target.value);
            clearError("secretAccessKey");
          }}
          autoComplete="new-password"
          spellCheck={false}
        />
      </FormField>
      {error && (
        <p ref={errorRef} tabIndex={-1} className="add-source-modal__error" role="alert">
          {error}
        </p>
      )}
      <div className="add-source-modal__actions add-source-modal__wrap">
        <button type="button" className="add-source-modal__btn" onClick={onClose}>
          Cancel
        </button>
        <TestConnectionAffordance
          type="s3"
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
