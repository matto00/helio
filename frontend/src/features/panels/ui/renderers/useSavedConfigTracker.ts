import { useCallback, useRef } from "react";

import { refreshHeldOutputs } from "../../state/outputFreshness";

export type SavedField = "sort" | "filters" | "pins";
const FIELDS: SavedField[] = ["sort", "filters", "pins"];

type PerField<T> = Record<SavedField, T>;

/** HEL-2043 (cycle 9): what this table KNOWS the server holds, per field, as a comparable key. It starts as the value the table was
 *  mounted with, becomes the value of each own write once that write has SUCCEEDED, and becomes an adopted applied value. A refresh
 *  that brings the known value (or the value of an own write still in flight) changed nothing; anything else is an applied change.
 *  A failed own write leaves the known value alone.
 *
 *  When an applied value is adopted while an own write for that field is in flight, the server may end on either value, so the table
 *  does not guess: when that write settles (either way) the Output is read again, and what that read brings is adopted if it differs
 *  from the known (applied) value. Screen and server agree after that read. */
export function useSavedConfigTracker(initial: PerField<string>) {
  const known = useRef<PerField<string>>({ ...initial });
  const inFlight = useRef<PerField<string | null>>({ sort: null, filters: null, pins: null });
  const reconcile = useRef<PerField<boolean>>({ sort: false, filters: false, pins: false });

  /** Registers an own write (its comparable key and its answer: true = the server holds it). */
  const track = useCallback((field: SavedField, key: string, answer: Promise<boolean>) => {
    inFlight.current[field] = key;
    void answer.then((ok) => {
      if (inFlight.current[field] === key) inFlight.current[field] = null;
      if (reconcile.current[field]) {
        reconcile.current[field] = false;
        refreshHeldOutputs();
        return;
      }
      if (ok) known.current[field] = key;
    });
  }, []);

  /** True when a refresh bringing `key` changed nothing for the field. */
  const isUnchanged = useCallback(
    (field: SavedField, key: string) =>
      key === known.current[field] || key === inFlight.current[field],
    [],
  );

  /** The applied value `key` was adopted. */
  const adopted = useCallback((field: SavedField, key: string) => {
    known.current[field] = key;
    if (inFlight.current[field] !== null) reconcile.current[field] = true;
  }, []);

  return { track, isUnchanged, adopted, fields: FIELDS };
}

export type SavedConfigTracker = ReturnType<typeof useSavedConfigTracker>;
