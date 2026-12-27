// HEL-2271: a signed source's secret: its state, create or paste, replace, remove. A secret (made by Helio or pasted)
// lives in this component's state only (never Redux, storage, a URL or a log); a pasted one is cleared once saved.

import { useEffect, useRef, useState, type FormEvent, type KeyboardEvent } from "react";

import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { ConfirmInline, TextField } from "../../../../shared/ui/index";
import {
  removeWebhookSigningSecret,
  setWebhookSigningSecret,
} from "../../services/dataSourceServiceWebhook";
import type { WebhookTokenStatus } from "../../types/webhookSourceConfig";
import { CopyButton } from "./CopyButton";
import type { SigningService } from "./signingServices";

type Action = "replace" | "remove";
type FocusTarget = "secret" | "cancel" | "create" | "noSecret" | "paste" | Action;

const when = (iso: string) => new Date(iso).toLocaleString();

interface SigningSecretControlsProps {
  sourceId: string;
  service: SigningService;
  status: WebhookTokenStatus;
  onChange: (status: WebhookTokenStatus) => void;
  /** False while the owner's `webhookSource` flag is off: a secret can then only be removed. */
  deliveriesOn: boolean;
}

export function SigningSecretControls({
  sourceId,
  service,
  status,
  onChange,
  deliveriesOn,
}: SigningSecretControlsProps) {
  const pasted = service.secret === "pasted";
  const [shown, setShown] = useState<string | null>(null);
  const [value, setValue] = useState("");
  const [replacing, setReplacing] = useState(false);
  const [confirming, setConfirming] = useState<Action | null>(null);
  const [pending, setPending] = useState<"save" | "remove" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [focusTarget, setFocusTarget] = useState<FocusTarget | null>(null);
  const secretRef = useRef<HTMLInputElement>(null);
  const pasteRef = useRef<HTMLInputElement>(null);
  const confirmRef = useRef<HTMLDivElement>(null);
  const createRef = useRef<HTMLButtonElement>(null);
  const replaceRef = useRef<HTMLButtonElement>(null);
  const removeRef = useRef<HTMLButtonElement>(null);
  const noSecretRef = useRef<HTMLParagraphElement>(null);

  // Every control here is swapped out by the action it starts, which would drop focus to the page: it is placed after
  // the render.
  useEffect(() => {
    if (focusTarget === null) return;
    const element =
      focusTarget === "cancel"
        ? confirmRef.current?.querySelector<HTMLButtonElement>(".ui-confirm-inline__cancel-btn")
        : {
            secret: secretRef,
            paste: pasteRef,
            create: createRef,
            replace: replaceRef,
            remove: removeRef,
            noSecret: noSecretRef,
          }[focusTarget].current;
    element?.focus();
    setFocusTarget(null);
  }, [focusTarget]);

  /** A new secret has no results yet: the server clears them. */
  function stored(createdAt: string) {
    onChange({ active: true, createdAt, lastDelivery: status.lastDelivery, stored: status.stored });
  }

  async function save(secret?: string) {
    setConfirming(null);
    setPending("save");
    setError(null);
    try {
      const made = await setWebhookSigningSecret(sourceId, secret);
      setValue("");
      setReplacing(false);
      setShown(made.secret ?? null);
      stored(made.createdAt);
      setFocusTarget(made.secret === undefined ? "replace" : "secret");
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to store the signing secret."));
      setFocusTarget(pasted ? "paste" : status.active ? "replace" : "create");
    } finally {
      setPending(null);
    }
  }

  async function remove() {
    setConfirming(null);
    setPending("remove");
    setError(null);
    try {
      await removeWebhookSigningSecret(sourceId);
      onChange({ active: false, lastDelivery: status.lastDelivery, stored: status.stored });
      setFocusTarget(!deliveriesOn ? "noSecret" : pasted ? "paste" : "create");
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to remove the signing secret."));
      setFocusTarget("remove");
    } finally {
      setPending(null);
    }
  }

  function ask(action: Action) {
    setShown(null);
    setValue("");
    setReplacing(false);
    setError(null);
    setConfirming(action);
    setFocusTarget("cancel");
  }

  function cancel() {
    if (confirming === null) return;
    setFocusTarget(confirming);
    setConfirming(null);
  }

  function confirm() {
    if (confirming === "remove") void remove();
    else if (!pasted) void save();
    else {
      setConfirming(null);
      setReplacing(true);
      setFocusTarget("paste");
    }
  }

  function handleConfirmKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      cancel();
    }
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending !== null) return;
    if (value.trim() === "") {
      setError("Paste the signing secret first.");
      return;
    }
    void save(value.trim());
  }

  const showPaste = pasted && deliveriesOn && (replacing || !status.active);
  const removeQuestion = `Remove the secret? Deliveries are refused until you ${
    pasted ? "paste" : "create"
  } one again.`;

  return (
    <div className="webhook-delivery__token">
      <h5 className="eyebrow webhook-delivery__label">Signing secret</h5>
      {status.active ? (
        <p className="webhook-delivery__text">
          <strong>{deliveriesOn ? "Secret stored" : "Secret not accepted"}</strong>
          {status.createdAt && ` · set ${when(status.createdAt)}`}
          {` · ${status.lastUsedAt ? `last used ${when(status.lastUsedAt)}` : "not used yet"}`}
        </p>
      ) : !deliveriesOn ? (
        // Focusable only by the script: removing here leaves no button to move focus to.
        <p ref={noSecretRef} tabIndex={-1} className="webhook-delivery__text">
          <strong>No signing secret</strong>
        </p>
      ) : (
        <div className="webhook-delivery__notice">
          <p className="webhook-delivery__text">
            <strong>No signing secret</strong>
          </p>
          <p className="webhook-delivery__text">
            Deliveries are being refused. {pasted ? "Paste" : "Create"} the secret below. A password
            reset removes it too.
          </p>
        </div>
      )}

      {shown !== null && (
        <div className="webhook-delivery__reveal">
          <p className="webhook-delivery__warning">
            Copy this secret into {service.label} now — it won&rsquo;t be shown again.
          </p>
          <div className="webhook-delivery__row">
            <TextField
              ref={secretRef}
              type="text"
              mono
              readOnly
              autoComplete="off"
              spellCheck={false}
              value={shown}
              aria-label="New signing secret"
              onFocus={(e) => e.currentTarget.select()}
            />
            <CopyButton value={shown} what="Secret" label="Copy secret" />
          </div>
          <button
            type="button"
            className="webhook-delivery__btn webhook-delivery__done"
            onClick={() => {
              setShown(null);
              setFocusTarget("replace");
            }}
          >
            Done
          </button>
        </div>
      )}

      {showPaste && confirming === null && (
        <form className="webhook-delivery__paste" noValidate onSubmit={handleSubmit}>
          <TextField
            ref={pasteRef}
            type="password"
            mono
            autoComplete="off"
            spellCheck={false}
            value={value}
            placeholder="whsec_…"
            aria-label={`${service.label} signing secret`}
            onChange={(e) => {
              setValue(e.target.value);
              setError(null);
            }}
          />
          <button
            type="submit"
            className="webhook-delivery__btn webhook-delivery__btn--primary"
            disabled={pending !== null}
          >
            {pending === "save" ? "Saving…" : "Save secret"}
          </button>
          {replacing && (
            <button
              type="button"
              className="webhook-delivery__btn"
              onClick={() => {
                setValue("");
                setReplacing(false);
                setError(null);
                setFocusTarget("replace");
              }}
            >
              Cancel
            </button>
          )}
        </form>
      )}

      {confirming !== null ? (
        <div ref={confirmRef} onKeyDown={handleConfirmKeyDown}>
          <ConfirmInline
            label={confirming === "replace" ? service.replaceWarning : removeQuestion}
            confirmLabel={confirming === "replace" ? "Replace" : "Remove"}
            confirmAriaLabel={`Confirm ${confirming} secret`}
            cancelAriaLabel={`Cancel ${confirming} secret`}
            onConfirm={confirm}
            onCancel={cancel}
            ignoreRepeatClicks
          />
        </div>
      ) : (
        <div className="webhook-delivery__actions">
          {status.active ? (
            <>
              {deliveriesOn && !replacing && (
                <button
                  ref={replaceRef}
                  type="button"
                  className="webhook-delivery__btn"
                  disabled={pending !== null}
                  onClick={() => ask("replace")}
                >
                  Replace secret
                </button>
              )}
              <button
                ref={removeRef}
                type="button"
                className="webhook-delivery__btn webhook-delivery__btn--danger"
                disabled={pending !== null}
                onClick={() => ask("remove")}
              >
                {pending === "remove" ? "Removing…" : "Remove secret"}
              </button>
            </>
          ) : !deliveriesOn || pasted ? null : (
            <button
              ref={createRef}
              type="button"
              className="webhook-delivery__btn webhook-delivery__btn--primary"
              disabled={pending !== null}
              onClick={() => void save()}
            >
              {pending === "save" ? "Creating…" : "Create secret"}
            </button>
          )}
        </div>
      )}
      <InlineError error={error} variant="banner" />
    </div>
  );
}
