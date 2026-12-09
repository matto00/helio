interface MiniSparkProps {
  values: readonly number[];
  className?: string;
}

const W = 100;
const H = 40;
const PAD = 3;

/** A decorative mini line chart: no axes, no labels, neutral ink (never the accent, DESIGN.md §0.3). Stretches to its box. */
export function MiniSpark({ values, className }: MiniSparkProps) {
  if (values.length < 2) return null;
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const step = W / (values.length - 1);
  const points = values
    .map(
      (v, i) =>
        `${(i * step).toFixed(2)},${(H - PAD - ((v - min) / span) * (H - PAD * 2)).toFixed(2)}`,
    )
    .join(" ");
  const classes = ["home-spark", className ?? null].filter(Boolean).join(" ");
  return (
    <svg
      className={classes}
      viewBox={`0 0 ${W} ${H}`}
      preserveAspectRatio="none"
      aria-hidden="true"
    >
      <polyline
        className="home-spark__line"
        points={points}
        fill="none"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
}
