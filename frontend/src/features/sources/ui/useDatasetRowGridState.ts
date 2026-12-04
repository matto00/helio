import { useRef, useState } from "react";

import type { ActiveCell } from "./datasetRowGridHelpers";

// The local state and refs of `DatasetRowGrid`, extracted verbatim from its body (a helper hook: the state still
// belongs to the grid's own fiber).
export function useDatasetRowGridState() {
  const [activeCell, setActiveCell] = useState<ActiveCell | null>(null);
  const [editingCell, setEditingCell] = useState<ActiveCell | null>(null);
  const [editValue, setEditValue] = useState("");
  const [cellErrors, setCellErrors] = useState<Record<string, string>>({});
  const [bannerError, setBannerError] = useState<string | null>(null);
  const [confirmDeleteRowId, setConfirmDeleteRowId] = useState<string | null>(null);
  // skeptic-final-2.md CR-B: add-row is a draft form (raw per-field editor strings, keyed by
  // field name), not an immediate all-`null` append -- the real backend 400s an all-`null`
  // append whenever any field is `required` with no declared default (`DatasetRowValidator`),
  // so the user must be able to fill those fields BEFORE submission.
  const [isAddingRow, setIsAddingRow] = useState(false);
  const [draftValues, setDraftValues] = useState<Record<string, string>>({});
  const [draftErrors, setDraftErrors] = useState<Record<string, string>>({});
  const [isAddRowSubmitting, setIsAddRowSubmitting] = useState(false);
  // HEL-1080 tasks.md 4.3a (skeptic round-5, REQUIRED): guards against a Tab-triggered
  // programmatic `.focus()` also firing the editor's own `blur` handler, which would otherwise
  // commit the SAME edit a second time. Cleared synchronously on the FIRST commit/cancel; every
  // later commit path for that edit no-ops.
  const editEndedRef = useRef(false);
  // design.md Decision 0 / tasks.md 4.2a: the grid's own DOM boundary, used to resolve the real
  // next/previous focusable element OUTSIDE the grid on Tab/Shift+Tab from inside an editor.
  const gridContainerRef = useRef<HTMLDivElement>(null);
  // HEL-1080 skeptic-final-1.md CR3: the editor `<input>`/`<textarea>` unmounts on every
  // commit/cancel, which drops real DOM focus to `<body>` (an unmounted element cannot remain
  // "focused"). Set to `true` exactly when the edit ended via Escape or a non-textarea Enter
  // (the two paths where there is a well-defined cell to return focus to); left `false` for a
  // blur triggered by the user clicking/tabbing somewhere else on purpose (returning focus there
  // would fight the click) and for the "no outside target" Tab fallback (design.md 4.3b: leave
  // the browser's own default traversal alone rather than yanking focus back).
  const pendingFocusReturnRef = useRef(false);
  // Tracks the PREVIOUS `editingCell` so the focus-return effect below only fires on an actual
  // editing->not-editing transition, never on first mount (where `editingCell` is already `null`
  // and there is nothing to "return" focus from).
  const prevEditingCellRef = useRef<ActiveCell | null>(null);
  // skeptic-final-2.md CR-D: named per-path focus-loss fixes -- refs to the Prev/Next buttons
  // (so the OTHER one can take focus when the pressed one becomes disabled) and to the
  // delete-confirm's own container (so its Cancel button can be autofocused on appearance).
  const prevButtonRef = useRef<HTMLButtonElement>(null);
  const nextButtonRef = useRef<HTMLButtonElement>(null);
  const confirmContainerRef = useRef<HTMLDivElement>(null);
  // skeptic-final-3.md CR-H: the add-row draft form's own two named focus-loss paths -- opening
  // it must move focus INTO the form (first field), and a successful Save must leave focus on a
  // deliberate target (the "Add row" button, once the form has unmounted) rather than nowhere.
  const draftContainerRef = useRef<HTMLDivElement>(null);
  const addRowButtonRef = useRef<HTMLButtonElement>(null);

  return {
    activeCell,
    setActiveCell,
    editingCell,
    setEditingCell,
    editValue,
    setEditValue,
    cellErrors,
    setCellErrors,
    bannerError,
    setBannerError,
    confirmDeleteRowId,
    setConfirmDeleteRowId,
    isAddingRow,
    setIsAddingRow,
    draftValues,
    setDraftValues,
    draftErrors,
    setDraftErrors,
    isAddRowSubmitting,
    setIsAddRowSubmitting,
    editEndedRef,
    gridContainerRef,
    pendingFocusReturnRef,
    prevEditingCellRef,
    prevButtonRef,
    nextButtonRef,
    confirmContainerRef,
    draftContainerRef,
    addRowButtonRef,
  };
}
