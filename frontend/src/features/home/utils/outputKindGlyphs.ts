import {
  ChartColumn,
  ChartGantt,
  Hash,
  LayoutGrid,
  ScrollText,
  Sparkles,
  Table,
} from "lucide-react";
import type { LucideIcon } from "lucide-react";

import { OUTPUT_KINDS, type OutputKind } from "../../pipelines/types/output";

/** The glyph an Output panel's large block carries in the Home icon preview, one per Output kind. Keyed by the union, so
 *  a new kind is a compile error here until it gets a glyph. None repeats a panel-type glyph, and none is the neutral
 *  `SquareDashed` an Output with no known kind draws (`TYPE_ICONS.output`). */
export const OUTPUT_KIND_GLYPHS: Record<OutputKind, LucideIcon> = {
  table: Table,
  metric: Hash,
  chart: ChartColumn,
  collection: LayoutGrid,
  timeline: ChartGantt,
  markdown: ScrollText,
  insight: Sparkles,
};

/** The Output kind the server reported for a panel, when this build knows it (an unknown value is treated as absent). */
export function knownOutputKind(value: unknown): OutputKind | undefined {
  return OUTPUT_KINDS.find((kind) => kind === value);
}
