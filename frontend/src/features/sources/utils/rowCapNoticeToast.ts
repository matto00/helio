import type { ToastInput } from "../../toasts/state/toastsSlice";

/**
 * HEL-2225: the toast for the `rowCapNotice` of a create or config-edit answer (schemas/sources/create-source-response.schema.json).
 * The text is the server's, shown verbatim, and the toast stays until dismissed (`duration: 0`) so closing the form cannot hide it.
 * Null when the answer carries no notice.
 */
export function rowCapNoticeToast(notice: string | undefined): ToastInput | null {
  if (typeof notice !== "string" || notice === "") return null;
  return { variant: "warning", message: notice, duration: 0 };
}
