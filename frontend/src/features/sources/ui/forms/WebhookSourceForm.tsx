// HEL-604: the Incoming webhook source form, rendered inside AddSourceModal for the `webhook` brand tile (behind the `webhookSource`
// flag). A push source has nothing to fetch or test: it is named, optionally told where the rows sit in a delivery, and created empty.
// Its token, or a signing service's secret (HEL-2271), is set afterwards on the source's page. Like the S3 form it
// owns its Create button.

import { useEffect, useRef, useState, type FormEvent } from "react";

import "./WebhookSourceForm.css";
import { useAppDispatch } from "../../../../hooks/reduxHooks";
import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { FormField, SegmentedRadioGroup, TextField } from "../../../../shared/ui/index";
import { useToast } from "../../../toasts/hooks/useToast";
import { createWebhookSource } from "../../services/dataSourceServiceWebhook";
import { fetchSources, setSelectedSourceId } from "../../state/sourcesSlice";
import { repeatText, type WebhookSender } from "../../types/webhookRepeatText";
import { parseKeyColumns } from "../../types/webhookRowKey";
import {
  WEBHOOK_CAP_NOTE,
  type WebhookRowKeep,
  type WebhookService,
  type WebhookSyncMode,
} from "../../types/webhookSourceConfig";
import type { BrandFormProps } from "../brandForms";
import { DedupeFields } from "../webhook/DedupeFields";
import { SIGNING_SERVICES } from "../webhook/signingServices";

const MAX_ROW_PATH = 200;

const SENDERS: readonly { value: WebhookSender; label: string }[] = [
  { value: "own", label: "Your own system" },
  ...(Object.keys(SIGNING_SERVICES) as WebhookService[]).map((value) => ({
    value,
    label: SIGNING_SERVICES[value].label,
  })),
];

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
  const [sender, setSender] = useState<WebhookSender>("own");
  const signing = sender === "own" ? undefined : SIGNING_SERVICES[sender];
  const [rowPath, setRowPath] = useState("");
  const [rowPathError, setRowPathError] = useState<string | null>(null);
  const [mode, setMode] = useState<WebhookSyncMode>("replace");
  // HEL-609: the duplicate settings, used only while rows are added.
  const [keyText, setKeyText] = useState("");
  const [keyError, setKeyError] = useState<string | null>(null);
  const [keep, setKeep] = useState<WebhookRowKeep>("last");
  const [skip, setSkip] = useState(false);
  const columns = parseKeyColumns(keyText).columns;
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
    const adding = mode === "incremental";
    const keys = parseKeyColumns(keyText);
    setKeyError(adding ? keys.problem : null);
    if (adding && keys.problem) return;
    const settings =
      adding && (keys.columns.length > 0 || skip)
        ? {
            rowKey: keys.columns.length > 0 ? { columns: keys.columns, keep } : null,
            skipRepeatedDeliveries: skip,
          }
        : undefined;

    setCreating(true);
    try {
      const path = selector || undefined;
      // `replace` is the default and is not sent.
      const syncMode = mode === "incremental" ? mode : undefined;
      const service = sender === "own" ? undefined : sender;
      const { source } = await (settings
        ? createWebhookSource(name.trim(), path, syncMode, service, settings)
        : service
          ? createWebhookSource(name.trim(), path, syncMode, service)
          : syncMode
            ? createWebhookSource(name.trim(), path, syncMode)
            : createWebhookSource(name.trim(), path));
      void dispatch(fetchSources());
      dispatch(setSelectedSourceId(source.id));
      pushToast({
        variant: "success",
        message: `Data source "${source.name}" created. Open it to ${
          signing ? `finish the set-up in ${signing.label}` : "create its token"
        }.`,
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
      <FormField label="Who sends the data?">
        <SegmentedRadioGroup
          label="Who sends the data?"
          options={SENDERS}
          value={sender}
          onChange={setSender}
        />
      </FormField>
      <p className="webhook-source-form__intro">
        {signing ? (
          <>
            {signing.label} sends signed events to this source. After creating it, open the source{" "}
            {signing.afterCreate}
          </>
        ) : (
          <>
            Another system sends rows to this source. After creating it, open the source to get its
            delivery URL and token. The sender must be able to set an Authorization header. GitHub
            and Stripe sign their requests instead: choose them above. Other senders that only sign
            (HMAC) are not supported.
          </>
        )}
      </p>
      <FormField
        label="Row path (optional)"
        htmlFor="webhook-row-path"
        error={rowPathError}
        errorId="webhook-row-path-error"
        hint={
          signing?.rowPathHint ??
          "Where the rows sit in each delivery, e.g. data.items. Left empty, the whole body is read."
        }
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
          placeholder={signing?.rowPathPlaceholder ?? "data.items"}
          autoComplete="off"
          spellCheck={false}
        />
      </FormField>
      <FormField
        label="Each delivery"
        hint={
          mode === "incremental"
            ? `${WEBHOOK_CAP_NOTE} ${repeatText(sender, columns.length > 0 ? keep : undefined, skip)}`
            : signing &&
              `${signing.label} sends one event in each delivery, so only the newest is kept. To keep every event, choose “Add to the existing rows”.`
        }
      >
        <SegmentedRadioGroup
          label="Each delivery"
          value={mode}
          onChange={setMode}
          options={MODE_OPTIONS}
        />
      </FormField>
      {mode === "incremental" && (
        <DedupeFields
          idPrefix="webhook-new"
          sender={sender}
          rowPath={rowPath.trim()}
          columnsText={keyText}
          onColumnsText={(text) => {
            setKeyText(text);
            setKeyError(null);
          }}
          keep={keep}
          onKeep={setKeep}
          skip={skip}
          onSkip={setSkip}
          columnsError={keyError}
        />
      )}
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
