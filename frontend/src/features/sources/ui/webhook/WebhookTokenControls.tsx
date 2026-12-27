// HEL-604: the source's ingest token: its state, create / replace / revoke, and the one-time display of a new one. A new token lives in
// this component's state only (never Redux, storage, a URL or a log) and is gone on Done, on replace or revoke, and with the component.

import { useEffect, useRef, useState, type KeyboardEvent } from "react";

import { extractErrorMessage } from "../../../../services/extractErrorMessage";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { ConfirmInline, TextField } from "../../../../shared/ui/index";
import { createWebhookToken, revokeWebhookToken } from "../../services/dataSourceServiceWebhook";
import type { WebhookTokenStatus } from "../../types/webhookSourceConfig";
import { CopyButton } from "./CopyButton";

type Action = "replace" | "revoke";
type FocusTarget = "token" | "cancel" | "create" | "noToken" | Action;

const CONFIRM_TEXT: Record<Action, string> = {
  replace:
    "Replace the token? The current token stops working at once, and senders get 401 until they use the new one.",
  revoke: "Revoke the token? Deliveries are refused until you create a new token.",
};

/** Creating a token is refused while the flag is off, so the usual "until you create a new token" would mislead. */
const REVOKE_WHILE_OFF =
  "Revoke the token? The sender will need a new one once deliveries are turned on again.";

const when = (iso: string) => new Date(iso).toLocaleString();

interface WebhookTokenControlsProps {
  sourceId: string;
  status: WebhookTokenStatus;
  onChange: (status: WebhookTokenStatus) => void;
  /** False while the owner's `webhookSource` flag is off: a token is then refused and cannot be made, but can still be revoked. */
  deliveriesOn: boolean;
}

export function WebhookTokenControls({
  sourceId,
  status,
  onChange,
  deliveriesOn,
}: WebhookTokenControlsProps) {
  const [token, setToken] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<Action | null>(null);
  const [pending, setPending] = useState<"create" | Action | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [focusTarget, setFocusTarget] = useState<FocusTarget | null>(null);
  const tokenRef = useRef<HTMLInputElement>(null);
  const confirmRef = useRef<HTMLDivElement>(null);
  const createRef = useRef<HTMLButtonElement>(null);
  const replaceRef = useRef<HTMLButtonElement>(null);
  const revokeRef = useRef<HTMLButtonElement>(null);
  const noTokenRef = useRef<HTMLParagraphElement>(null);

  // Every control here is swapped out by the action it starts, which would drop focus to the page: it is placed after the render.
  useEffect(() => {
    if (focusTarget === null) return;
    const element =
      focusTarget === "cancel"
        ? confirmRef.current?.querySelector<HTMLButtonElement>(".ui-confirm-inline__cancel-btn")
        : {
            token: tokenRef,
            create: createRef,
            replace: replaceRef,
            revoke: revokeRef,
            noToken: noTokenRef,
          }[focusTarget].current;
    element?.focus();
    setFocusTarget(null);
  }, [focusTarget]);

  async function create(action: "create" | "replace") {
    setConfirming(null);
    setPending(action);
    setError(null);
    try {
      const created = await createWebhookToken(sourceId);
      setToken(created.token);
      onChange({
        active: true,
        createdAt: created.createdAt,
        lastDelivery: status.lastDelivery,
        stored: status.stored,
      });
      setFocusTarget("token");
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to create the token."));
      setFocusTarget(action);
    } finally {
      setPending(null);
    }
  }

  async function revoke() {
    setConfirming(null);
    setPending("revoke");
    setError(null);
    try {
      await revokeWebhookToken(sourceId);
      onChange({ active: false, lastDelivery: status.lastDelivery, stored: status.stored });
      setFocusTarget(deliveriesOn ? "create" : "noToken");
    } catch (err) {
      setError(extractErrorMessage(err, "Failed to revoke the token."));
      setFocusTarget("revoke");
    } finally {
      setPending(null);
    }
  }

  function ask(action: Action) {
    setToken(null);
    setError(null);
    setConfirming(action);
    setFocusTarget("cancel");
  }

  function cancel() {
    if (confirming === null) return;
    setFocusTarget(confirming);
    setConfirming(null);
  }

  function handleConfirmKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") {
      event.preventDefault();
      cancel();
    }
  }

  return (
    <div className="webhook-delivery__token">
      <h5 className="eyebrow webhook-delivery__label">Token</h5>
      {status.active ? (
        <p className="webhook-delivery__text">
          <strong>{deliveriesOn ? "Active token" : "Token not accepted"}</strong>
          {status.createdAt && ` · created ${when(status.createdAt)}`}
          {` · ${status.lastUsedAt ? `last used ${when(status.lastUsedAt)}` : "not used yet"}`}
        </p>
      ) : !deliveriesOn ? (
        // Focusable only by the script: revoking here leaves no button to move focus to.
        <p ref={noTokenRef} tabIndex={-1} className="webhook-delivery__text">
          <strong>No token</strong>
        </p>
      ) : (
        <div className="webhook-delivery__notice">
          <p className="webhook-delivery__text">
            <strong>No active token</strong>
          </p>
          <p className="webhook-delivery__text">
            Deliveries are being refused. Create a token and give it to the sender. A password reset
            removes this token too.
          </p>
        </div>
      )}

      {token !== null && (
        <div className="webhook-delivery__reveal">
          <p className="webhook-delivery__warning">
            Copy this token now — it won&rsquo;t be shown again.
          </p>
          <div className="webhook-delivery__row">
            <TextField
              ref={tokenRef}
              type="text"
              mono
              readOnly
              autoComplete="off"
              spellCheck={false}
              value={token}
              aria-label="New ingest token"
              onFocus={(e) => e.currentTarget.select()}
            />
            <CopyButton value={token} what="Token" label="Copy token" />
          </div>
          <button
            type="button"
            className="webhook-delivery__btn webhook-delivery__done"
            onClick={() => {
              setToken(null);
              setFocusTarget("replace");
            }}
          >
            Done
          </button>
        </div>
      )}

      {confirming !== null ? (
        <div ref={confirmRef} onKeyDown={handleConfirmKeyDown}>
          <ConfirmInline
            label={
              confirming === "revoke" && !deliveriesOn ? REVOKE_WHILE_OFF : CONFIRM_TEXT[confirming]
            }
            confirmLabel={confirming === "replace" ? "Replace" : "Revoke"}
            confirmAriaLabel={`Confirm ${confirming} token`}
            cancelAriaLabel={`Cancel ${confirming} token`}
            onConfirm={() => void (confirming === "replace" ? create("replace") : revoke())}
            onCancel={cancel}
            ignoreRepeatClicks
          />
        </div>
      ) : (
        <div className="webhook-delivery__actions">
          {status.active ? (
            <>
              {deliveriesOn && (
                <button
                  ref={replaceRef}
                  type="button"
                  className="webhook-delivery__btn"
                  disabled={pending !== null}
                  onClick={() => ask("replace")}
                >
                  {pending === "replace" ? "Replacing…" : "Replace token"}
                </button>
              )}
              <button
                ref={revokeRef}
                type="button"
                className="webhook-delivery__btn webhook-delivery__btn--danger"
                disabled={pending !== null}
                onClick={() => ask("revoke")}
              >
                {pending === "revoke" ? "Revoking…" : "Revoke token"}
              </button>
            </>
          ) : !deliveriesOn ? null : (
            <button
              ref={createRef}
              type="button"
              className="webhook-delivery__btn webhook-delivery__btn--primary"
              disabled={pending !== null}
              onClick={() => void create("create")}
            >
              {pending === "create" ? "Creating…" : "Create token"}
            </button>
          )}
        </div>
      )}
      <InlineError error={error} variant="banner" />
    </div>
  );
}
