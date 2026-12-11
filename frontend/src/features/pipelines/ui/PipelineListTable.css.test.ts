import fs from "fs";
import path from "path";

import { expectTapExpander, findMediaBlock } from "../../../shared/ui/tapTargetTestUtils";

// DESIGN.md section 3: every touch-reachable row action clears 44 px through the gated ::after expander. The Move to
// button (HEL-2035) reuses the Share button's class, so that class carries the expander as the Delete button's does.
const css = fs.readFileSync(path.join(__dirname, "PipelineListTable.css"), "utf-8");
const touch = findMediaBlock(css, "max-width: 768px), (pointer: coarse");

describe("PipelineListTable.css touch targets (HEL-2035)", () => {
  it("gives the Move to / Share button a 44 px tap expander", () => {
    expectTapExpander(touch, ".pipeline-list-table__share-btn");
  });

  it("keeps the Delete button's tap expander", () => {
    expectTapExpander(touch, ".pipeline-list-table__delete-btn");
  });
});
