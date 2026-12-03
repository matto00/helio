/**
 * HEL-1765 design D1/D2/D3: the one response cap of helio-mcp's bounded read tools, the whole-entity fit helper, and the
 * list-page envelope (with its in-response marker) the list tools share.
 */

const DEFAULT_CAP = 25_000;

/** Positive-integer cap from a raw env value, else the 25,000-character default. */
export function parseReadResponseCap(raw: string | undefined): number {
  if (raw === undefined) return DEFAULT_CAP;
  const parsed = Number(raw);
  return Number.isInteger(parsed) && parsed > 0 ? parsed : DEFAULT_CAP;
}

/** The longest text (in UTF-16 units, the `.length` of the exact text block) a bounded read returns. Half of the ~50,000
 *  characters below which Claude Code does not count a result, and under the file-save threshold it showed at 57 KB. */
export const READ_RESPONSE_CAP_CHARS: number = parseReadResponseCap(
  process.env["HELIO_MCP_READ_RESPONSE_CAP_CHARS"],
);

export interface FitResult {
  /** how many leading entities are kept */
  count: number;
  /** the first entity alone exceeds the cap (the only case a list/row response is over it) */
  oversized: boolean;
}

/** The longest prefix of `entities` whose rendered envelope (markers included: `render` must build the REAL final text for
 *  a given kept prefix) is at most `cap`; at least one entity when any exist. Never cuts serialized text. */
export function fitToCap<T>(entities: T[], render: (kept: T[]) => string, cap: number): FitResult {
  if (entities.length === 0) return { count: 0, oversized: false };
  const fits = (n: number): boolean => render(entities.slice(0, n)).length <= cap;
  if (!fits(1)) return { count: 1, oversized: true };
  let lo = 1;
  let hi = entities.length;
  while (lo < hi) {
    const mid = Math.ceil((lo + hi) / 2);
    if (fits(mid)) lo = mid;
    else hi = mid - 1;
  }
  return { count: lo, oversized: false };
}

export type StoppedBy = "end" | "limit" | "cap";

export function stoppedBy(more: boolean, cut: boolean): StoppedBy {
  if (!more) return "end";
  return cut ? "cap" : "limit";
}

/** One sentence naming what stopped the page and how to continue. */
function stopReason(by: StoppedBy): string {
  return by === "cap"
    ? `the ${READ_RESPONSE_CAP_CHARS.toLocaleString("en-US")}-character response cap`
    : "the page size";
}

export interface ListPage {
  returned: number;
  total: number;
  offset: number;
  stoppedBy: StoppedBy;
  next?: { offset: number };
  note?: string;
}

/** Text of a paged list envelope `{items, total, offset, limit, page}` (plus `oversizedEntity` when flagged), fitted to the
 *  cap by whole items. `available` is the page the source returned (at most `limit` items starting at `offset`). */
export function renderListPage<T>(
  available: T[],
  total: number,
  offset: number,
  limit: number,
  cap: number = READ_RESPONSE_CAP_CHARS,
): string {
  const build = (kept: T[], oversized: boolean): string => {
    const more = offset + kept.length < total;
    const by = stoppedBy(more, kept.length < available.length);
    const nextOffset = offset + kept.length;
    const page: ListPage = {
      returned: kept.length,
      total,
      offset,
      stoppedBy: by,
      ...(more
        ? {
            next: { offset: nextOffset },
            note: `${kept.length} of ${total} returned (stopped by ${stopReason(by)}); call again with offset: ${nextOffset}.`,
          }
        : {}),
    };
    return JSON.stringify(
      { items: kept, total, offset, limit, page, ...(oversized ? { oversizedEntity: true } : {}) },
      null,
      2,
    );
  };
  const { count, oversized } = fitToCap(available, (kept) => build(kept, false), cap);
  return build(available.slice(0, count), oversized);
}
