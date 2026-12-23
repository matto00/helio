// HEL-1907 D8: the edit form's state. Every control change goes through `set`, which marks that control touched; the patch is built
// from the touched set only (see `editSourceSettings.ts`).

import { useState } from "react";

import type { RestSource, SqlSource } from "../types/dataSource";
import {
  buildConfigPatch,
  initEditState,
  type EditFormState,
  type EditKey,
} from "./editSourceSettings";

export function useEditSourceSettings(source: RestSource | SqlSource) {
  const [state, setState] = useState<EditFormState>(() => initEditState(source));
  const [touched, setTouched] = useState<ReadonlySet<EditKey>>(new Set());

  function set<K extends EditKey>(key: K, value: EditFormState[K]) {
    setState((prev) => ({ ...prev, [key]: value }));
    setTouched((prev) => new Set(prev).add(key));
  }

  /** A save succeeded (even when the follow-up read failed): the stored config now holds every touched value, so the saved source is the
   *  new baseline and nothing is touched. A later save then sends only what changed since. */
  function rebase(saved: RestSource | SqlSource) {
    setState(initEditState(saved));
    setTouched(new Set());
  }

  return {
    state,
    touched,
    set,
    rebase,
    /** `sheets`: the source is a Google Sheets source, so `parameters` is sent as the whole map with a parsed spreadsheet id. */
    build: (sheets = false) => buildConfigPatch(source, state, touched, sheets),
  };
}

export type EditSourceSettingsForm = ReturnType<typeof useEditSourceSettings>;
