// HEL-2033: the `live-output` grid slot of the pipeline body: the live Output column inside its scroller, with the pane
// handle that sizes it (the column handle before the slot in the three-column layout, the disclosure handle at the top of
// the open section). Kept out of `PipelineSpineLayout.tsx` to hold that file under its size budget.

import type { ComponentProps } from "react";

import { LiveOutputColumn } from "../liveOutput/LiveOutputColumn";
import type { PaneSizeStore } from "./PaneSizeStore";
import { DisclosureOutputHandle, OUTPUT_PANE_ID, OutputColumnHandle } from "./SpinePaneHandles";

type ColumnProps = Omit<ComponentProps<typeof LiveOutputColumn>, "layout" | "expanded">;

interface SpineOutputSlotProps extends ColumnProps {
  store: PaneSizeStore;
  threeColumns: boolean;
  /** The narrow-desktop section is open. */
  open: boolean;
}

export function SpineOutputSlot({ store, threeColumns, open, ...column }: SpineOutputSlotProps) {
  const disclosureOpen = !threeColumns && open;
  return (
    <>
      {threeColumns && <OutputColumnHandle store={store} />}
      <div
        className={`spine-body__live-output${disclosureOpen ? " spine-body__live-output--open" : ""}`}
      >
        {disclosureOpen && <DisclosureOutputHandle store={store} />}
        <div id={OUTPUT_PANE_ID} className="spine-body__live-output-scroll">
          <LiveOutputColumn
            {...column}
            layout={threeColumns ? "column" : "disclosure"}
            expanded={open}
          />
        </div>
      </div>
    </>
  );
}
