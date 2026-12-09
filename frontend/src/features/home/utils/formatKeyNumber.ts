// Compact display of a headline number and its change.

/** "$392K", "128.59", "39 refunds"-style: compact for large values, a unit suffix unless it is a currency code. */
export function formatKeyNumber(value: number, unit: string | null): string {
  const big = Math.abs(value) >= 10_000;
  if (unit !== null && ["USD", "EUR", "GBP", "CAD", "AUD", "JPY"].includes(unit)) {
    return new Intl.NumberFormat("en-US", {
      style: "currency",
      currency: unit,
      notation: big ? "compact" : "standard",
      maximumFractionDigits: big ? 1 : Math.abs(value) >= 100 ? 0 : 2,
    }).format(value);
  }
  const text = new Intl.NumberFormat("en-US", {
    notation: big ? "compact" : "standard",
    maximumFractionDigits: big ? 1 : 2,
  }).format(value);
  if (unit === null || unit === "") return text;
  return unit === "%" ? `${text}%` : `${text} ${unit}`;
}

/** "▲ 4.2%" / "▼ 1%" / "No change": shape carries direction (no colour); a 0.05% wobble reads as no change. */
export function formatChange(pct: number | null, delta: number | null): string | null {
  if (pct === null && delta === null) return null;
  const basis = pct ?? 0;
  if (pct !== null ? Math.abs(basis) < 0.05 : delta === 0) return "No change";
  if (pct === null)
    return `${(delta ?? 0) > 0 ? "▲" : "▼"} ${formatKeyNumber(Math.abs(delta ?? 0), null)}`;
  const rounded =
    Math.abs(pct) >= 10 ? Math.round(Math.abs(pct)) : Math.round(Math.abs(pct) * 10) / 10;
  return `${pct > 0 ? "▲" : "▼"} ${rounded}%`;
}

const WINDOW_TEXT: Record<string, string> = {
  previous_run: "vs previous run",
  day: "vs yesterday",
  week: "vs last week",
  month: "vs last month",
  custom: "vs earlier",
};

export function changeWindowText(window: string): string {
  return WINDOW_TEXT[window] ?? "vs earlier";
}
