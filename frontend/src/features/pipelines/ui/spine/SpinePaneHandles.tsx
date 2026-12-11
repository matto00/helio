// HEL-2033 (design.md D5/D8): the four pane handles of the desktop pipeline page and where each one sits. The steps-list and
// column-Output handles are absolute children of `.spine-body` (never inside a scroller), placed in the DOM right after the
// steps list and right before the Output so the tab order follows the page; the editor/preview handle is a zero-height flex
// item between the editor and the preview; the disclosure Output handle is the first child of the OUTER Output section,
// above its scroller.

import type { PaneSizeStore } from "./PaneSizeStore";
import { SpinePaneHandle } from "./SpinePaneHandle";

export const SPINE_PANE_ID = "pipeline-spine-pane";
export const EDITOR_PANE_ID = "pipeline-editor-pane";
export const OUTPUT_PANE_ID = "pipeline-output-pane";

/** The steps-list handle: the element right after the steps list in `.spine-body`. */
export function SpineStepsHandle({ store }: { store: PaneSizeStore }) {
  return (
    <SpinePaneHandle
      store={store}
      pane="spine"
      orientation="vertical"
      label="Resize steps list"
      controlsId={SPINE_PANE_ID}
      direction={1}
      className="spine-pane-handle spine-pane-handle--spine"
    />
  );
}

/** The three-column layout's Output handle: the element right before the Output column in `.spine-body`. */
export function OutputColumnHandle({ store }: { store: PaneSizeStore }) {
  return (
    <SpinePaneHandle
      store={store}
      pane="output"
      orientation="vertical"
      label="Resize output pane"
      controlsId={OUTPUT_PANE_ID}
      direction={-1}
      className="spine-pane-handle spine-pane-handle--output"
    />
  );
}

/** Between the editor and the preview; rendered only while a step is selected. */
export function EditorSplitHandle({ store }: { store: PaneSizeStore }) {
  return (
    <div className="spine-body__editor-split">
      <SpinePaneHandle
        store={store}
        pane="editor"
        orientation="horizontal"
        label="Resize step editor and preview"
        controlsId={EDITOR_PANE_ID}
        direction={1}
        className="spine-pane-handle spine-pane-handle--editor"
      />
    </div>
  );
}

/** The narrow-desktop Output section's top edge; rendered only while the section is open. */
export function DisclosureOutputHandle({ store }: { store: PaneSizeStore }) {
  return (
    <SpinePaneHandle
      store={store}
      pane="disclosureOutput"
      orientation="horizontal"
      label="Resize output pane"
      controlsId={OUTPUT_PANE_ID}
      direction={-1}
      className="spine-pane-handle spine-pane-handle--disclosure"
    />
  );
}
