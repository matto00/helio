import type { ToastInput } from "../../toasts/state/toastsSlice";
import type { PatchSet } from "../types/patchSet";
import { canUndoPatchSet, undoUnavailableReason } from "../undoSupport";
import { LONG_TOAST_DURATION_MS } from "./undoToast";

/** The toast after a journaled apply (HEL-2176), shared by the review page and the assistant's proposal card. It offers
 *  Undo, kept up until clicked (`duration: 0`), only when the server can undo every edit of `patchSet`; otherwise it says
 *  in plain words why Undo is not offered and stays long enough to read. `onUndo` is the Undo click. */
export function appliedToast(patchSet: PatchSet, onUndo: () => void): ToastInput {
  if (canUndoPatchSet(patchSet)) {
    return {
      variant: "success",
      message: "Applied.",
      duration: 0,
      action: { label: "Undo", onClick: onUndo },
    };
  }
  return {
    variant: "success",
    message: `Applied. ${undoUnavailableReason(patchSet) ?? "Undo isn't available for this change."}`,
    duration: LONG_TOAST_DURATION_MS,
  };
}
