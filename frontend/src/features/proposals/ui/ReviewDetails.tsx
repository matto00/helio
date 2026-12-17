import { useId, useState } from "react";
import { ChevronDown, ChevronRight } from "lucide-react";

import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { redactSecrets } from "../../../shared/resourceNames";
import "./ReviewDetails.css";

interface DetailBlock {
  label: string;
  value: unknown;
}

interface ReviewDetailsProps {
  /** The raw value shown as one block (the proposal as received). */
  value?: unknown;
  /** Labelled raw blocks instead of one value (a patch-set edit's Before and After). */
  blocks?: DetailBlock[];
  /** Accessible name for the toggle when several share a page ("Show details for edit 2"); the visible text stays
   *  "Show details". */
  label?: string;
}

const pretty = (value: unknown): string => JSON.stringify(redactSecrets(value), null, 2) ?? "—";

/** HEL-2042 D6: the "Show details" toggle every proposal review keeps for the raw JSON. A real button with
 *  `aria-expanded`/`aria-controls`; the region is not mounted while collapsed; secrets read `***`. */
export function ReviewDetails({ value, blocks, label }: ReviewDetailsProps) {
  const [open, setOpen] = useState(false);
  const regionId = useId();
  const text = open ? "Hide details" : "Show details";
  // The disclosure chevron the app's other toggles use (ToolCallIndicator): right when closed, down when open.
  const Chevron = open ? ChevronDown : ChevronRight;
  const name = label === undefined ? undefined : open ? label.replace("Show", "Hide") : label;
  return (
    <div className="review-details">
      <button
        type="button"
        className="review-details__toggle"
        aria-expanded={open}
        aria-controls={regionId}
        aria-label={name}
        onClick={() => setOpen((v) => !v)}
      >
        <Chevron className="review-details__chevron" aria-hidden="true" size={ICON_SIZE.sm} />
        {text}
      </button>
      {open && (
        <div id={regionId} className="review-details__region">
          {(blocks ?? [{ label: "", value }]).map((block, i) => (
            <div key={i} className="review-details__block">
              {block.label !== "" && <p className="review-details__label">{block.label}</p>}
              <pre className="review-details__json mono">{pretty(block.value)}</pre>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
