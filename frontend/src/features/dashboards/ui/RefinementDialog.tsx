import { useEffect, useId, useRef, type FormEvent } from "react";
import { useNavigate } from "react-router-dom";

import { InlineError } from "../../../shared/chrome/InlineError";
import { BottomSheet } from "../../../shared/motion/BottomSheet";
import { useRestoreFocusAfterClose } from "../../../shared/chrome/useRestoreFocusAfterClose";
import { AiNotice } from "../../../shared/ui/AiNotice";
import { FormField } from "../../../shared/ui/FormField";
import { Spinner } from "../../../shared/ui/Spinner";
import { Textarea } from "../../../shared/ui/Textarea";
import { MessageTurn } from "../../assistant/ui/MessageTurn";
import { useRefinementConversation } from "../hooks/useRefinementConversation";
import type { AuthoringErrorKind } from "../types/authoring";
import "../../ask/ui/ask.css";
import "./RefinementDialog.css";

/** The "Dashboard actions" kebab trigger of either shell (the desktop meta row and the phone command bar render exactly one). The
 *  opener is a kebab menu item that unmounts, so focus returns here on close. */
export const REFINEMENT_RESTORE_FOCUS_SELECTOR = 'button[aria-label="Dashboard actions"]';

interface RefinementDialogProps {
  open: boolean;
  onClose: () => void;
  /** REQUIRED: the dialog always targets the currently-open dashboard, never a user-typed id (`refinement-chat-surface`
   *  spec). `App.tsx` gates mounting on `selectedDashboardId !== null`. */
  dashboardId: string;
  /** Where focus returns when the opener has unmounted (default: the "Dashboard actions" kebab). */
  restoreFocusSelector?: string;
}

/** Per-kind error copy (HEL-401 design.md D5), reusing `AuthoringErrorKind` unchanged. */
function errorCopyFor(kind: AuthoringErrorKind | null, rawMessage: string): string {
  switch (kind) {
    case "ModelFailure":
      return "The AI model had trouble responding. Please try again.";
    case "BudgetExceeded":
      return "This conversation has used its available token budget. Start a new conversation to continue.";
    default:
      return rawMessage;
  }
}

/** "Refine with AI" (HEL-411; HEL-2032): the shared `BottomSheet` at size `md`, like the panel ask: a centred 540px dialog above
 *  768px, the swipe sheet at and below it. In the ask's order: the labelled field and its submit (spinner inside it while
 *  pending), a status live region, the result (the conversation thread, then "Review & apply"), then the banner error. A completed
 *  turn never navigates or applies anything: only "Review & apply" hands the latest patch set to `/patch-sets/review`. */
export function RefinementDialog({
  open,
  onClose,
  dashboardId,
  restoreFocusSelector = REFINEMENT_RESTORE_FOCUS_SELECTOR,
}: RefinementDialogProps) {
  const navigate = useNavigate();
  const conversation = useRefinementConversation(dashboardId, open);
  const { phase, message, thread, latestPatchSet, error, errorKind } = conversation;
  const fieldId = useId();
  const hintId = useId();
  const fieldRef = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    if (!open) return;
    // The dialog is shown by Modal's own effect, after this component's: focus the field once it can take it.
    const timer = window.setTimeout(() => fieldRef.current?.focus(), 0);
    return () => window.clearTimeout(timer);
  }, [open]);
  useRestoreFocusAfterClose(open, restoreFocusSelector);

  function handleClosed() {
    conversation.reset();
    onClose();
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    conversation.submit();
  }

  // The conversation's natural endpoint: forgets the stored conversation and hands the latest working patch set to the existing,
  // unmodified Patch Set Review flow. Closing by the close button instead keeps the draft for the next open.
  function handleReviewAndApply() {
    const patchSet = conversation.takeForReview();
    if (!patchSet) return;
    navigate("/patch-sets/review", { state: { patchSet } });
    handleClosed();
  }

  const pending = phase === "loading";
  const isFollowUp = thread.length > 0;
  const announcement = pending
    ? "Composing your patch set…"
    : phase === "idle" && latestPatchSet !== null
      ? "Patch set ready."
      : "";

  return (
    <BottomSheet
      open={open}
      title="Refine with AI"
      size="md"
      onClosed={handleClosed}
      className="refinement-dialog"
    >
      {/* Mounted only while open: `Modal` renders its children inside the closed `<dialog>`, and this dialog is mounted on every
          dashboard, so a closed one would leave a hidden form in the page. The thread and the rest of the state live in the hook. */}
      {open && (
        <div className="ask-panel">
          <p className="refinement-dialog__description">
            Describe a change to this dashboard. We&rsquo;ll draft a reviewable patch set — nothing
            changes until you accept it.
          </p>
          <AiNotice variant="conversation" />
          <form className="ask-form" onSubmit={handleSubmit}>
            <FormField
              label="Describe a change"
              htmlFor={fieldId}
              hintId={hintId}
              hint="Enter to send, Shift+Enter for a new line."
            >
              <Textarea
                id={fieldId}
                ref={fieldRef}
                className="ask-form__field"
                rows={4}
                value={message}
                onChange={(event) => conversation.setMessage(event.target.value)}
                placeholder={
                  isFollowUp
                    ? "e.g. Make that a bar chart, group by month"
                    : "e.g. Add a table of top customers by revenue"
                }
                aria-describedby={hintId}
                disabled={pending}
                submitOnEnter
              />
            </FormField>
            <div className="ask-form__actions">
              <button
                type="submit"
                className="ui-modal-btn ui-modal-btn--primary"
                disabled={pending || message.trim().length === 0}
              >
                {pending ? (
                  <>
                    <Spinner /> Composing your patch set…
                  </>
                ) : isFollowUp ? (
                  "Send"
                ) : (
                  "Propose changes"
                )}
              </button>
            </div>
          </form>
          <p className="sr-only" role="status">
            {announcement}
          </p>
          {isFollowUp && (
            <div className="refinement-dialog__thread" aria-label="Conversation">
              {thread.map((turn, index) => (
                <MessageTurn key={index} role={turn.role} text={turn.text} />
              ))}
            </div>
          )}
          {latestPatchSet !== null && !pending && (
            <div className="refinement-dialog__review">
              <button type="button" className="ui-modal-btn" onClick={handleReviewAndApply}>
                Review &amp; apply
              </button>
            </div>
          )}
          {phase === "error" && (
            <div className="refinement-dialog__error">
              <InlineError
                variant="banner"
                error={errorCopyFor(errorKind, error ?? "")}
                onRetry={conversation.errorRetryable ? conversation.retry : undefined}
              />
              {errorKind === "InvalidProposal" && (
                <p className="refinement-dialog__hint">
                  Try refining your message with more specific detail.
                </p>
              )}
              {errorKind === "BudgetExceeded" && (
                <button type="button" className="ui-modal-btn" onClick={conversation.startNew}>
                  Start a new conversation
                </button>
              )}
            </div>
          )}
        </div>
      )}
    </BottomSheet>
  );
}
