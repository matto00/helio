import { useState, type ReactNode } from "react";

import { InlineError } from "../../../../shared/chrome/InlineError";
import { Modal } from "../../../../shared/ui/Modal";

interface ProposalFrameProps {
  /** The dialog's title and the modal's accessible name. */
  fullSizeTitle: string;
  body: ReactNode;
  /** The recorded failure being retried, shown beside the buttons. */
  failure?: ReactNode;
  /** A request error or a stale refusal, shown beside the buttons. */
  error?: string | null;
  /** The buttons; rendered once, inline or in the full-size dialog's footer. */
  actions: ReactNode;
}

/** The actionable part of a card (HEL-2043 D8): the review body inline with its buttons and an "Open full size" that
 *  moves the SAME body and buttons into a dialog (rendered once, never duplicated). A failure, a request error and a
 *  stale refusal sit directly above the buttons, inline and in the dialog's footer, so the reason is where the click
 *  was even when the body is taller than the screen. */
export function ProposalFrame({
  fullSizeTitle,
  body,
  failure,
  error,
  actions,
}: ProposalFrameProps) {
  const [fullSize, setFullSize] = useState(false);
  const messages = (
    <>
      {failure}
      <InlineError variant="banner" error={error} />
    </>
  );
  return fullSize ? (
    <>
      <p className="proposal-card__hint">Open in the full size view.</p>
      <Modal
        open
        onClose={() => setFullSize(false)}
        size="lg"
        title={fullSizeTitle}
        description="Nothing is applied until you choose Apply."
        footer={
          <div className="proposal-card__footer">
            {messages}
            <div className="proposal-card__actions">{actions}</div>
          </div>
        }
      >
        {body}
      </Modal>
    </>
  ) : (
    <>
      <div className="proposal-card__body">{body}</div>
      {messages}
      <div className="proposal-card__actions">
        {actions}
        <button
          type="button"
          className="ui-modal-btn ui-modal-btn--secondary"
          onClick={() => setFullSize(true)}
        >
          Open full size
        </button>
      </div>
    </>
  );
}
