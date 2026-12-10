import type { ReactElement } from "react";
import {
  AlignLeft,
  ClipboardList,
  FileText,
  Image as ImageIcon,
  Layers,
  Minus,
} from "lucide-react";

import { ICON_SIZE } from "../../../shared/ui/iconSize";
import type { PanelKind } from "../types/panel";

/** The content-panel rows of the Add-panel picker. */
export const CONTENT_PANEL_KINDS: { kind: PanelKind; label: string; icon: ReactElement }[] = [
  { kind: "text", label: "Text", icon: <FileText size={ICON_SIZE.md} /> },
  { kind: "markdown", label: "Markdown", icon: <AlignLeft size={ICON_SIZE.md} /> },
  { kind: "image", label: "Image", icon: <ImageIcon size={ICON_SIZE.md} /> },
  { kind: "divider", label: "Divider", icon: <Minus size={ICON_SIZE.md} /> },
  // HEL-1084 design.md D6 — unlike the other four, activating Form doesn't
  // create a panel directly: it switches the modal into the dataset step.
  { kind: "form", label: "Form", icon: <ClipboardList size={ICON_SIZE.md} /> },
  // HEL-2028: like Form, activating Group opens a second step (the title and the panels to group).
  { kind: "group", label: "Group", icon: <Layers size={ICON_SIZE.md} /> },
];
