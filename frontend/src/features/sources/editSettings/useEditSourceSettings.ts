// HEL-1907 D8: the edit form's state. Every control change goes through `set`, which marks that control touched; the patch is built
// from the touched set only (see `editSourceSettings.ts`).

import { useState } from "react";

import {
  buildConfigPatch,
  initEditState,
  type EditableSource,
  type EditFormState,
  type EditKey,
} from "./editSourceSettings";
import { isWarehouseSource } from "./editWarehouseSettings";

export function useEditSourceSettings(source: EditableSource) {
  const [typed, setState] = useState<EditFormState>(() => initEditState(source));
  const [touched, setTouched] = useState<ReadonlySet<EditKey>>(new Set());

  // HEL-2321: a BigQuery or Snowflake form can stay open while its source is read again, and the list then holds settings saved
  // elsewhere. Its untouched controls follow the stored values; touched ones keep what was typed.
  let state = typed;
  let unsaved = false;
  if (isWarehouseSource(source)) {
    const stored = initEditState(source);
    state = { ...stored, ...Object.fromEntries([...touched].map((key) => [key, typed[key]])) };
    unsaved = [...touched].some((key) => String(typed[key]).trim() !== String(stored[key]).trim());
  }

  function set<K extends EditKey>(key: K, value: EditFormState[K]) {
    setState((prev) => ({ ...prev, [key]: value }));
    setTouched((prev) => new Set(prev).add(key));
  }

  /** A save succeeded (even when the follow-up read failed): the stored config now holds every touched value, so the saved source is the
   *  new baseline and nothing is touched. A later save then sends only what changed since. */
  function rebase(saved: EditableSource) {
    setState(initEditState(saved));
    setTouched(new Set());
  }

  return {
    state,
    /** BigQuery and Snowflake only: a typed value differs from the stored one. */
    unsaved,
    touched,
    set,
    rebase,
    /** `sheets`: the source is a Google Sheets source, so `parameters` is sent as the whole map with a parsed spreadsheet id. */
    build: (sheets = false) => buildConfigPatch(source, state, touched, sheets),
  };
}

export type EditSourceSettingsForm = ReturnType<typeof useEditSourceSettings>;
