// HEL-2321 D6a: how a column read of a BigQuery or Snowflake source ended, in its edit form.

import { InlineError } from "../../../shared/chrome/InlineError";
import type { ColumnReadOutcome } from "../state/columnReadsSlice";

const UNREAD = "The source could not be read";

function errorOf(outcome: ColumnReadOutcome | undefined, hasColumns: boolean): string | null {
  switch (outcome?.kind) {
    case "failed": {
      const unread = hasColumns ? `The old columns stay. ${UNREAD}` : UNREAD;
      return outcome.reason ? `${unread}: ${outcome.reason}` : `${unread}.`;
    }
    case "savedUnread":
      return `Saved, but the source could not be read: ${outcome.reason}`;
    case "notSaved":
      return `The settings were not saved: ${outcome.reason}`;
    case "saveUnknown":
      return outcome.reason ?? "It is not known whether the settings were saved.";
    default:
      return null;
  }
}

interface ColumnReadNoticeProps {
  outcome: ColumnReadOutcome | undefined;
  /** The source holds columns a failed read can leave as they are. */
  hasColumns: boolean;
}

export function ColumnReadNotice({ outcome, hasColumns }: ColumnReadNoticeProps) {
  return (
    <>
      <InlineError error={errorOf(outcome, hasColumns)} variant="banner" />
      {/* Always on the page, so a screen reader hears the text arrive. */}
      <p role="status" className="edit-source-settings__read-done">
        {outcome?.kind === "read" ? "The columns were read." : null}
        {outcome?.kind === "none" ? "No columns were found." : null}
      </p>
    </>
  );
}
