import { LayoutDashboard } from "lucide-react";
import { type MobileNavSheetItem } from "../chrome/MobileNavSheet";

// `PointerEvent`/`setPointerCapture` polyfills for the drag-to-dismiss tests
// below live in `src/test/jest.setup.ts` (jsdom implements neither).

export const items: MobileNavSheetItem[] = [
  { id: "dash-1", name: "Ops Overview", isActive: true },
  { id: "dash-2", name: "Growth", isActive: false },
];

export const emptyState = {
  icon: <LayoutDashboard />,
  title: "No dashboards yet",
  description: "Create your first dashboard to start visualizing data.",
};

export type HarnessPhase = "idle" | "pending" | "settled";
