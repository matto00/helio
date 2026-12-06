// The tokens table's horizontal scroller (HEL-1858): the shared `useScrollEdges` hook drives the `--left`/`--right`
// scroll-edge cue classes (as Connectors' `.connectors-page__scroll` does) and, only while the table really
// overflows, makes the wrapper a labelled keyboard-focusable region -- the same contract as `SortableTable`'s
// `scrollClassNames`/`scrollAriaLabel`. It is its own component so the hook mounts together with the wrapper
// (the table is only rendered once there is at least one token).

import type { ReactNode } from "react";

import { useScrollEdges } from "../../../shared/ui/index";

const SCROLLER = "api-tokens-section__table-scroll";

interface ApiTokensTableScrollProps {
  children: ReactNode;
}

export function ApiTokensTableScroll({ children }: ApiTokensTableScrollProps) {
  const { ref, edges } = useScrollEdges<HTMLDivElement>();
  const classes = [
    SCROLLER,
    edges.left ? `${SCROLLER}--left` : null,
    edges.right ? `${SCROLLER}--right` : null,
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <div
      className={classes}
      ref={ref}
      role={edges.overflowing ? "region" : undefined}
      aria-label={edges.overflowing ? "API tokens table" : undefined}
      tabIndex={edges.overflowing ? 0 : undefined}
    >
      {children}
    </div>
  );
}
