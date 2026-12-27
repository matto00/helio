import { isAxiosError } from "axios";

/** HEL-2288: the server's refusal to read a source that bills for every read without being asked. */
export function isSourceReadBilled(err: unknown): boolean {
  return (
    isAxiosError(err) &&
    (err.response?.data as { code?: unknown } | undefined)?.code === "SOURCE_READ_BILLED"
  );
}
