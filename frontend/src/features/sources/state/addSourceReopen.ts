// HEL-514 D6: the Add source modal reopened after the round trip to Google. `addSourceReopen` lives in the `sources` slice, SEPARATE from
// `addModalOpen`: the hosts open the modal when EITHER is set, so the open is DERIVED. Nothing opens the modal by flipping a flag
// that a page's own unmount cleanup (StrictMode runs it at mount) could flip back.

import type { SheetsFormValues } from "../googleSheets/googleSheetsReturnState";
import type { TwitchFormValues } from "../twitch/twitchReturnState";

export interface AddSourceReopen {
  /** The brand tile to select (`google_sheets`, `twitch`). */
  brandId: string;
  values: SheetsFormValues | TwitchFormValues;
  /** `pathname + search` the user left from; the reopen is shown only while the pathname matches. */
  returnPath: string;
  /** The Add source step was nested in another modal (create pipeline, add root), which the return cannot restore. */
  nested: boolean;
  savedAt: number;
}

/** The pathname of the reopen's `returnPath`, or null for an unparseable one. */
export function reopenPathname(reopen: AddSourceReopen): string | null {
  try {
    return new URL(reopen.returnPath, "http://helio.invalid").pathname;
  } catch {
    return null;
  }
}

/** The reopen for `pathname`, or null when there is none or it belongs to another route. */
export function reopenFor(
  reopen: AddSourceReopen | null | undefined,
  pathname: string,
): AddSourceReopen | null {
  return reopen && reopenPathname(reopen) === pathname ? reopen : null;
}

interface OpenState {
  // Optional on the wire of a hand-built test state; the slice's own initial state is `null`.
  sources: { addModalOpen: boolean; addSourceReopen?: AddSourceReopen | null };
}

/** The ONE rule both redux hosts use to render the modal: the open flag, or a reopen saved for this very route. */
export function selectAddSourceOpen(state: OpenState, pathname: string): boolean {
  return state.sources.addModalOpen || reopenFor(state.sources.addSourceReopen, pathname) !== null;
}
