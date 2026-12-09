import { ChartNoAxesColumn, Database, Pencil } from "lucide-react";
import { Link } from "react-router-dom";

import { relativeShelfTime } from "../utils/relativeShelfTime";
import type { RecentChange, RecentChangeKind } from "../utils/recentChanges";

const ICONS: Record<RecentChangeKind, typeof Database> = {
  extreme: ChartNoAxesColumn,
  data: Database,
  edit: Pencil,
};

/** a small feed of what moved lately. It fills the room Needs attention and Up next leave when both
 *  are empty; with nothing to list it renders nothing. */
export function RecentlyChanged({
  changes,
  now,
}: {
  changes: readonly RecentChange[];
  now: number;
}) {
  if (changes.length === 0) return null;
  return (
    <section className="home-card-panel home-recent" aria-labelledby="home-recent-heading">
      <h2 id="home-recent-heading" className="eyebrow home-section__title">
        Recently changed
      </h2>
      <ul className="home-recent__list">
        {changes.map((change) => {
          const Icon = ICONS[change.kind];
          return (
            <li key={change.key}>
              <Link to={`/dashboards/${change.dashboardId}`} className="home-recent__row">
                <Icon size={14} aria-hidden="true" className="home-recent__icon" />
                <span className="home-recent__text">{change.text}</span>
                <time
                  className="home-recent__time mono"
                  dateTime={new Date(change.at).toISOString()}
                >
                  {relativeShelfTime(new Date(change.at).toISOString(), now)}
                </time>
              </Link>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
