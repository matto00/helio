// HEL-604: the Incoming webhook source form, rendered inside AddSourceModal for the `webhook` brand tile (behind the `webhookSource`
// flag). A push source has nothing to fetch or test: it is named, optionally told where the rows sit in a delivery, and created empty.
// Its token is made afterwards on the source's page. Like the S3 form it owns its Create button.

import { useEffect, useRef, useState, type FormEvent } from "react";

import "./WebhookSourceForm.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { FormField, SegmentedRadioGroup, TextField } from "../../../../shared/ui/index";
import { useToast } from "../../../toasts/hooks/useToast";
import { createWebhookSource } from "../../services/dataSourceServiceWebhook";
import { fetchSources, setSelectedSourceId } from "../../state/sourcesSlice";
import {
  WEBHOOK_CAP_NOTE,
  WEBHOOK_REPEAT_NOTE,
  type WebhookSyncMode,
} from "../../types/webhookSourceConfig";
import type { BrandFormProps } from "../brandForms";

const MAX_ROW_PATH = 200;

const MODE_OPTIONS = [
  { value: "replace", label: "Replace all rows" },
  { value: "incremental", label: "Add to the existing rows" },
] as const;

/** The server's rule (non-empty dot-separated segments, at most 200 characters), checked here to save the round trip. */
function rowPathProblem(value: string): string | null {
  if (value === "") return null;
  if (value.length > MAX_ROW_PATH) return `The row path can be at most ${MAX_ROW_PATH} characters.`;
  if (value.split(".").some((segment) => segment.trim() === "")) {
    return "Use dot-separated names, e.g. data.items.";
  }
  return null;
}

export function WebhookSourceForm({
  name,
  formId,
  onSubmitStart,
  onNameMissing,
  onCreated,
  onClose,
}: BrandFormProps) {
  const dispatch = useAppDispatch();
  const { push: pushToast } = useToast();
  const [rowPath, setRowPath] = useState("");
  const [rowPathError, setRowPathError] = useState<string | null>(null);
  const [mode, setMode] = useState<WebhookSyncMode>("replace");
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const errorRef = useRef<HTMLParagraphElement>(null);

  // The Create button is disabled while saving, which drops focus to the page; a refusal moves it to the announced message instead.
  useEffect(() => {
    if (error) errorRef.current?.focus();
  }, [error]);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (event.target !== event.currentTarget || creating) return;
    onSubmitStart?.();
    setError(null);
    if (!name.trim()) {
      onNameMissing("Name is required.");
      return;
    }
    const selector = rowPath.trim();
    const problem = rowPathProblem(selector);
    setRowPathError(problem);
    if (problem) return;

    setCreating(true);
    try {
      const path = selector || undefined;
      // `replace` is the default and is not sent.
      const { source } = await (mode === "incremental"
        ? createWebhookSource(name.trim(), path, mode)
        : createWebhookSource(name.trim(), path));
      void dispatch(fetchSources());
      dispatch(setSelectedSourceId(source.id));
      pushToast({
        variant: "success",
        message: `Data source "${source.name}" created. Open it to create its token.`,
      });
      onCreated(source.id);
      onClose();
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to create source."));
    } finally {
      setCreating(false);
    }
  }

  return (
    <form id={formId} className="webhook-source-form" noValidate onSubmit={handleSubmit}>
      <p className="webhook-source-form__intro">
        Another system sends rows to this source. After creating it, open the source to get its
        delivery URL and token. The sender must be able to set an Authorization header; senders that
        only sign their requests (HMAC) are not supported.
      </p>
      <FormField
        label="Row path (optional)"
        htmlFor="webhook-row-path"
        error={rowPathError}
        errorId="webhook-row-path-error"
        hint="Where the rows sit in each delivery, e.g. data.items. Left empty, the whole body is read."
        hintId="webhook-row-path-hint"
      >
        <TextField
          id="webhook-row-path"
          value={rowPath}
          aria-invalid={rowPathError ? true : undefined}
          aria-describedby={rowPathError ? "webhook-row-path-error" : "webhook-row-path-hint"}
          onChange={(e) => {
            setRowPath(e.target.value);
            setRowPathError(null);
          }}
          placeholder="data.items"
          autoComplete="off"
          spellCheck={false}
        />
      </FormField>
      <FormField
        label="Each delivery"
        hint={mode === "incremental" ? `${WEBHOOK_CAP_NOTE} ${WEBHOOK_REPEAT_NOTE}` : undefined}
      >
        <SegmentedRadioGroup
          label="Each delivery"
          value={mode}
          onChange={setMode}
          options={MODE_OPTIONS}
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
