// HEL-2276 D10 -- a joint read's failures, shaped as the single request's: callers branch on `response.status` and
// `response.data`, and a cancelled read is told apart from a failed one.

import { AxiosError, AxiosHeaders, CanceledError } from "axios";

export function statusError(status: number, data: unknown): AxiosError {
  const config = { headers: new AxiosHeaders() };
  return new AxiosError(
    `Request failed with status code ${status}`,
    status >= 500 ? AxiosError.ERR_BAD_RESPONSE : AxiosError.ERR_BAD_REQUEST,
    config,
    null,
    { status, statusText: "", data, headers: {}, config },
  );
}

export function networkError(): AxiosError {
  return new AxiosError("Network Error", AxiosError.ERR_NETWORK);
}

export function cancelledError(): Error {
  return new CanceledError("canceled");
}
