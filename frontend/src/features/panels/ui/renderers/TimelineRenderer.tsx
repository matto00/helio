import "./TimelineRenderer.css";
import { formatColumnValue } from "./columnFormatting";

interface TimelineRendererProps {
  /** Bound-column mapping from the Output's `TimelineOutputConfig`. */
  fieldMapping: Record<string, string>;
  sort: "asc" | "desc";
  /** Fetched snapshot rows (string cells, aligned to `headers`) — one row per
   *  rendered entry, the table fetch path (mirrors `CollectionRenderer`). */
  rawRows?: string[][] | null;
  /** Column names aligned to each `rawRows` row. */
  headers?: string[] | null;
}

/** An ISO-8601 date or date-time (`2026-12-05`, `2026-12-05T00:00:00Z`). Anything else (`06:40`, `42`, free text) is shown as given. */
const ISO_DATE =
  /^\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?)?$/;
const MIDNIGHT_UTC = /^\d{4}-\d{2}-\d{2}(?:[T ]00:00(?::00(?:\.0+)?)?(?:Z|\+00:?00)?)?$/;

/** The entry's time as people read it, in the app's date format (the table `date` column format, medium). A date or a
 *  midnight-UTC stamp is a calendar day, so it is shown as that UTC day in every timezone; a stamp with a time of day
 *  keeps the viewer's timezone and adds the time. Values that are not ISO dates are returned unchanged. */
export function formatTimelineTime(raw: string): string {
  const value = raw.trim();
  if (!ISO_DATE.test(value)) return raw;
  if (MIDNIGHT_UTC.test(value)) {
    return formatColumnValue({ type: "date" }, value, { timeZone: "UTC" });
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return raw;
  return new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" }).format(
    date,
  );
}

interface TimelineEntry {
  time: string;
  event: string;
}

/** Compares two `time` cell values for the chronological sort. Numeric
 *  strings compare numerically; everything else (including ISO-8601
 *  timestamps, which sort correctly lexically) compares as plain strings —
 *  no parsing/normalization is attempted (design.md risk note: "the pipeline
 *  produces the shape"). */
function compareTimeValues(a: string, b: string): number {
  const numA = Number(a);
  const numB = Number(b);
  if (a.trim() !== "" && b.trim() !== "" && Number.isFinite(numA) && Number.isFinite(numB)) {
    return numA - numB;
  }
  return a < b ? -1 : a > b ? 1 : 0;
}

/** Map fetched rows to `{ time, event }` entries using the bound
 *  `fieldMapping.time` / `fieldMapping.event` columns, then sort
 *  chronologically per `timelineOptions.sort`. */
function buildEntries(
  rows: string[][],
  headers: string[],
  fieldMapping: Record<string, string>,
  sort: "asc" | "desc",
): TimelineEntry[] {
  const timeCol = fieldMapping.time ? headers.indexOf(fieldMapping.time) : -1;
  const eventCol = fieldMapping.event ? headers.indexOf(fieldMapping.event) : -1;

  const entries = rows.map((row) => ({
    time: timeCol >= 0 ? (row[timeCol] ?? "") : "",
    event: eventCol >= 0 ? (row[eventCol] ?? "") : "",
  }));

  const sorted = [...entries].sort((a, b) => compareTimeValues(a.time, b.time));
  return sort === "desc" ? sorted.reverse() : sorted;
}

/** Timeline body — renders bound rows as a vertical, chronologically ordered
 *  event list (HEL-317): one marker + connector + time + description per
 *  entry, ordered per `timelineOptions.sort`. The trailing connector is
 *  suppressed on the last entry so a single row degrades cleanly. */
export function TimelineRenderer({ fieldMapping, sort, rawRows, headers }: TimelineRendererProps) {
  // No rows → "No data" state rather than an empty body.
  if (!rawRows || rawRows.length === 0 || !headers) {
    return (
      <div className="panel-content panel-content--state">
        <span className="panel-content__state-label">No data</span>
      </div>
    );
  }

  const entries = buildEntries(rawRows, headers, fieldMapping, sort);

  return (
    <div className="panel-content panel-content--timeline">
      <ol className="panel-content__timeline-list">
        {entries.map((entry, index) => (
          <li
            key={index}
            className={`panel-content__timeline-entry${
              index === entries.length - 1 ? " panel-content__timeline-entry--last" : ""
            }`}
          >
            <span className="panel-content__timeline-marker" aria-hidden="true" />
            <div className="panel-content__timeline-body">
              {ISO_DATE.test(entry.time.trim()) ? (
                <time className="panel-content__timeline-time" dateTime={entry.time.trim()}>
                  {formatTimelineTime(entry.time)}
                </time>
              ) : (
                <span className="panel-content__timeline-time">{entry.time}</span>
              )}
              <span className="panel-content__timeline-event">{entry.event}</span>
            </div>
          </li>
        ))}
      </ol>
    </div>
  );
}
