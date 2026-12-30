import { useUpdatesDelayed } from "../../services/updatesDelayed";

/** HEL-2276 D11: "Updates delayed" beside the refresh time, while a refresh or the run stream is being refused. The
 *  status element is always there, so a screen reader hears the words when they arrive; empty, it takes no room. */
export function UpdatesDelayedNotice() {
  const delayed = useUpdatesDelayed();
  return (
    <span className="dashboard-meta-row__delayed" role="status">
      {delayed ? "Updates delayed" : ""}
    </span>
  );
}
