import { Link } from "react-router-dom";

import { ReviewDetails } from "../../../proposals/ui/ReviewDetails";
import type { ProposalOutcome, ProposalOutcomeLink } from "../../proposalOutcomeTypes";
import { readableReason } from "./reasonText";

const ROUTE_BY_KIND: Record<ProposalOutcomeLink["kind"], string> = {
  dashboard: "/dashboards",
  pipeline: "/pipelines",
  dataSource: "/sources",
};

interface OutcomeViewProps {
  outcome: ProposalOutcome;
  /** The proposal as sent, kept behind "Show details" once it is applied (no request: nothing is re-previewed). */
  input: unknown;
  stalled: boolean;
  onCheckAgain: () => void;
}

/** What the server recorded for one proposal (HEL-2043 D8), as the card's text: applying (or still applying after the
 *  poll window), applied with links and notes, rejected, and a failure's reason. A failure is announced as an alert. */
export function OutcomeView({ outcome, input, stalled, onCheckAgain }: OutcomeViewProps) {
  switch (outcome.status) {
    case "applying":
      return stalled ? (
        <div className="proposal-card__status">
          <p>Still applying. This can take a while for a pipeline.</p>
          <button
            type="button"
            className="ui-modal-btn ui-modal-btn--secondary"
            onClick={onCheckAgain}
          >
            Check again
          </button>
        </div>
      ) : (
        <p className="proposal-card__status">Applying…</p>
      );
    case "applied":
      return (
        <div className="proposal-card__applied">
          <p className="proposal-card__status">Applied</p>
          {outcome.links.length > 0 && (
            <ul className="proposal-card__links">
              {outcome.links.map((link) => (
                <li key={`${link.kind}:${link.id}`}>
                  <Link to={`${ROUTE_BY_KIND[link.kind]}/${link.id}`}>{link.name}</Link>
                </li>
              ))}
            </ul>
          )}
          {outcome.notes.length > 0 && (
            <ul className="proposal-card__notes">
              {outcome.notes.map((note) => (
                <li key={note}>{note}</li>
              ))}
            </ul>
          )}
          <ReviewDetails value={input} />
        </div>
      );
    case "rejected":
      return <p className="proposal-card__status">Rejected</p>;
    case "failed":
      return (
        <p className="proposal-card__failure" role="alert">
          {`Didn't apply: ${outcome.reason ? readableReason(outcome.reason) : "something went wrong."}`}
        </p>
      );
    case "interrupted":
      return (
        <p className="proposal-card__failure" role="alert">
          {outcome.reason
            ? readableReason(outcome.reason)
            : "The apply did not finish. Check the objects it was creating."}
        </p>
      );
  }
}
