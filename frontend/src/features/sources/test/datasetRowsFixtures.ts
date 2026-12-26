// HEL-2286: shared values for the dataset load-failure tests. No mocks here: each test file declares its own `jest.mock`.
import { AxiosError } from "axios";

import type { DatasetSchemaResponse, RowListResponse, RowResponseRow } from "../types/dataSource";

export const EMPTY_TEXT = "This dataset has no rows yet.";

export const nameSchema: DatasetSchemaResponse = {
  fields: [{ name: "name", type: "string", required: false }],
};

export function row(id: string, value: string): RowResponseRow {
  return { id, seq: 0, updatedAt: "2026-01-01T00:00:00Z", data: [value] };
}

export function page(rows: RowResponseRow[], nextCursor?: number): RowListResponse {
  return { rows, total: rows.length, ...(nextCursor !== undefined ? { nextCursor } : {}) };
}

export function httpError(status: number, message?: string): AxiosError {
  const err = new AxiosError(`Request failed with status code ${status}`);
  const data = message === undefined ? {} : { message };
  err.response = { status, data, statusText: "", headers: {}, config: {} as never };
  return err;
}

/** A promise the test settles by hand, to order two requests. */
export function deferred<T>(): {
  promise: Promise<T>;
  resolve: (value: T) => void;
  reject: (reason: unknown) => void;
} {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}
