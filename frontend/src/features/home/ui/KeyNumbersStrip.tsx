import { Link } from "react-router-dom";

import { changeWindowText, formatChange, formatKeyNumber } from "../utils/formatKeyNumber";
import type { KeyNumber } from "../utils/keyNumbers";
import { MiniSpark } from "./MiniSpark";

interface KeyNumbersStripProps {
  numbers: readonly KeyNumber[];
}

/** the shelf dashboards' headline numbers, each with its change against a baseline and a tiny
 *  sparkline. Calm by design: the change is text and a shape, in neutral ink, never red or green. Renders nothing when
 *  there is nothing to show (no metric panels, or the reads failed), so a quiet or new account is unchanged. */
export function KeyNumbersStrip({ numbers }: KeyNumbersStripProps) {
  // Nothing to show means nothing rendered, loading included, so an account with no key numbers never moves. For an
  // account that has them the strip arrives after the page paints (it needs each shelf dashboard's panels and Outputs)
  // and moves the shelf and the run timeline down, once, by its rendered height plus the one row gap that comes with its grid row: an owner-approved exception to HEL-1665's
  // zero-movement rule (ticket.md, Owner Rulings, 2026-12-09).
  if (numbers.length === 0) return null;
  return (
    <section className="home-keynums" aria-labelledby="home-keynums-heading">
      <h2 id="home-keynums-heading" className="sr-only">
        Key numbers
      </h2>
      <ul className="home-keynums__grid">
        {numbers.map((item) => {
          const change = formatChange(item.change.pct, item.change.delta);
          return (
            <li key={item.outputId} className="home-keynums__item">
              <Link to={`/dashboards/${item.dashboardId}`} className="home-keynum">
                <span className="home-keynum__label">{item.label}</span>
                <span className="home-keynum__value mono">
                  {formatKeyNumber(item.change.value, item.unit)}
                </span>
                <span className="home-keynum__foot">
                  <span className="home-keynum__change mono">
                    {change === null ? "First reading" : change}
                    {change !== null && change !== "No change" ? (
                      <span className="home-keynum__window">
                        {" "}
                        {changeWindowText(item.change.window)}
                      </span>
                    ) : null}
                  </span>
                  <MiniSpark values={item.spark} className="home-keynum__spark" />
                </span>
              </Link>
              <p className="home-keynums__source">{item.dashboardName}</p>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
