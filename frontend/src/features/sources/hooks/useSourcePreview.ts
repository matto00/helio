import { useMemo, useRef, useState } from "react";

import { orderColumns } from "../../panels/state/columnOrder";
import {
  classifyRequestError,
  type RequestErrorKind,
} from "../../../services/classifyRequestError";
import {
  fetchCsvPreview,
  fetchRestPreview,
  type RestPreviewResponse,
} from "../services/dataSourceService";
import type { DataSource } from "../types/dataSource";
import { labelForKind } from "../utils/labelForKind";
import { reportSourceReadCleared, reportSourceReadFailed } from "./sourceReadFailures";

/** One source's preview. HEL-587: the rows and the file they came from are one value, tagged with the source they are
 *  of, so they are cleared together and an answer for a source that is no longer shown is dropped. */
interface PreviewState {
  sourceId: string;
  /** New on every reset: an answer is kept only while the state it was asked from is still this one (HEL-2316). */
  token: object;
  rows: Record<string, unknown>[] | null;
  headers: string[] | undefined;
  newestObject: RestPreviewResponse["newestObject"];
  isLoading: boolean;
  // D5a — `error` is a real, retryable fetch failure; `unsupported` is the deterministic "Preview is not supported for
  // <kind> sources" message, which is not a failure and must never carry Retry.
  error: string | null;
  errorKind: RequestErrorKind | null;
  unsupported: string | null;
}

function idle(sourceId: string): PreviewState {
  return {
    sourceId,
    token: {},
    rows: null,
    headers: undefined,
    newestObject: undefined,
    isLoading: false,
    error: null,
    errorKind: null,
    unsupported: null,
  };
}

/** The read-only preview of the source shown in the detail panel. */
export function useSourcePreview(source: DataSource) {
  const [state, setState] = useState(() => idle(source.id));
  // Adjusted during render, not in an effect, so another source's rows are never painted, even for one frame.
  if (state.sourceId !== source.id) setState(idle(source.id));
  const shown = state.sourceId === source.id ? state : idle(source.id);
  const drops = useRef(0);

  async function load() {
    const sourceId = source.id;
    const since = drops.current;
    const { token } = shown;
    const settle = (next: Partial<PreviewState>) =>
      setState((prev) => (prev.token === token ? { ...prev, ...next } : prev));
    settle({ isLoading: true, error: null, errorKind: null, unsupported: null });
    try {
      if (source.type === "csv" || source.type === "dataset") {
        const result = await fetchCsvPreview(sourceId, 25);
        settle({
          headers: result.headers,
          rows: result.rows.map((row) =>
            Object.fromEntries(result.headers.map((h, i) => [h, row[i] ?? null])),
          ),
          newestObject: undefined,
          isLoading: false,
        });
        // HEL-604: a webhook source's preview reads its stored rows, in the same shape.
      } else if (
        ["rest_api", "gcs", "s3", "webhook", "twitch", "snowflake"].includes(source.type)
      ) {
        const result = await fetchRestPreview(sourceId);
        settle({
          headers: undefined,
          rows: result.rows,
          newestObject: result.newestObject,
          isLoading: false,
        });
      } else {
        // Deterministic capability limitation, not a caught error — never run through classifyRequestError.
        settle({
          unsupported: `Preview is not supported for ${labelForKind(source.type)} sources.`,
          rows: null,
          newestObject: undefined,
          isLoading: false,
        });
        return;
      }
      reportSourceReadCleared(sourceId);
    } catch (err) {
      const classified = classifyRequestError(err, "Failed to fetch preview.");
      // A read asked before the settings changed says nothing about them, so its text is left out.
      reportSourceReadFailed(sourceId, drops.current === since ? classified.message : undefined);
      settle({
        error: classified.message,
        errorKind: classified.kind,
        rows: null,
        newestObject: undefined,
        isLoading: false,
      });
    }
  }

  /** Back to the empty state, ignoring any answer still on its way: the source's settings changed. No read is made. */
  function drop() {
    const sourceId = source.id;
    drops.current += 1;
    reportSourceReadCleared(sourceId);
    setState((prev) => (prev.sourceId === sourceId ? idle(sourceId) : prev));
  }

  // HEL-2285: rows that arrive without a column list are shown in the schema's column order, not the grid's natural sort;
  // a column the saved schema does not have yet follows.
  const { rows, headers } = shown;
  const { inferredSchema } = source;
  const rowHeaders = useMemo(() => {
    if (headers !== undefined || rows === null || rows.length === 0) return headers;
    const names = new Set<string>();
    for (const row of rows) for (const name of Object.keys(row)) names.add(name);
    return orderColumns(
      names,
      inferredSchema.map((field) => field.name),
    );
  }, [rows, headers, inferredSchema]);

  return { ...shown, headers: rowHeaders, load, drop };
}
