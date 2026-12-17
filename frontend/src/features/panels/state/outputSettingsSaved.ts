// HEL-2172 D4: the one call a service makes when an Output's settings were saved in this tab. Dependency-free (it imports only the
// same-tab registry and the server clock), so the metadata cache can register its write-through here without a cycle: it imports
// `outputService`, which calls this.

import { serverNowMs } from "../../dashboards/tabs/serverClock";
import type { Output } from "../../pipelines/types/output";
import { recordOutputSettingsSaved } from "./localOutputSettings";

let writeThrough: ((output: Output) => void) | null = null;

/** The metadata cache registers itself at module load: an Output a save returned is written straight through to it. */
export function setOutputWriteThrough(hook: (output: Output) => void): void {
  writeThrough = hook;
}

/** Records that `output`'s settings were saved in this tab, at the response's own `updatedAt` (an instant sampled after the
 *  response when it carries none), and writes the returned Output through to the metadata cache. Called INSIDE the service
 *  function that made the HTTP call, on success, before it returns to any caller: no thunk or hook unmount can skip it. */
export function noteOutputSettingsSaved(output: Output): void {
  const savedAt = Date.parse(output.updatedAt);
  recordOutputSettingsSaved(output.id, Number.isFinite(savedAt) ? savedAt : serverNowMs());
  writeThrough?.(output);
}
