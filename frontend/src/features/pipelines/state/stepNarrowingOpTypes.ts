// Op-type catalog and step icons (split out of stepNarrowing.ts, HEL-1966; moved verbatim).

import type { OpType } from "../types/step";
import {
  TextAlignStart,
  ArrowLeftRight,
  ArrowUp,
  ArrowUpDown,
  Award,
  ChartColumn,
  Calculator,
  CalendarDays,
  SquareCheckBig,
  ClipboardCheck,
  Files,
  Funnel,
  Group,
  Heading,
  HelpCircle,
  Layers,
  Link2,
  List,
  PaintBucket,
  PenLine,
  Pencil,
  Repeat2,
  Save,
  Sparkles,
  Table2,
  Tags,
  Type,
} from "lucide-react";
import type { LucideIcon } from "lucide-react";

// OP_TYPES drives the picker dropdown and resolves every loaded step's op type. Every op with a
// registered editor is listed. `join` (HEL-958) ships JoinConfig.tsx and, like `union`/`lookup`
// (HEL-384/HEL-386), an ACL pre-flight on its second source. `assert` (HEL-454 / 419-A) is purely
// local (no second-DataSource reference, no ACL pre-flight) -- a pass-through step like
// `filter`/`limit`/`sort`, with a full editor (AssertConfig.tsx).
export const OP_TYPES: OpType[] = [
  { id: "select", label: "Select fields", icon: SquareCheckBig },
  { id: "rename", label: "Rename column", icon: Pencil },
  { id: "filter", label: "Filter rows", icon: Funnel },
  { id: "compute", label: "Compute column", icon: Calculator },
  { id: "aggregate", label: "Group & aggregate", icon: ChartColumn },
  { id: "cast", label: "Cast type", icon: ArrowLeftRight },
  { id: "limit", label: "Limit rows", icon: ArrowUp },
  { id: "sort", label: "Sort rows", icon: ArrowUpDown },
  { id: "splittext", label: "Split text", icon: TextAlignStart },
  { id: "extractheadings", label: "Extract headings", icon: Heading },
  { id: "chunkbytokencount", label: "Chunk by token count", icon: Layers },
  { id: "datebucket", label: "Date bucket", icon: CalendarDays },
  { id: "pivot", label: "Pivot (long → wide)", icon: Table2 },
  { id: "window", label: "Window (rank / running / rolling)", icon: Award },
  { id: "unpivot", label: "Unpivot (wide → long)", icon: List },
  { id: "dedupe", label: "Dedupe rows", icon: Files },
  { id: "fillnull", label: "Fill null / impute", icon: PaintBucket },
  { id: "stringops", label: "String operation", icon: Type },
  { id: "union", label: "Union / append rows", icon: Group },
  { id: "lookup", label: "Lookup / enrich", icon: Tags },
  { id: "join", label: "Join tables", icon: Link2 },
  { id: "assert", label: "Assert / validate", icon: ClipboardCheck },
  // `upsertsource` (HEL-1102) is the fourth async/repo-touching op -- like
  // `union`/`lookup`, it ships a full editor (UpsertSourceConfig.tsx) and
  // its own ownership check (design.md Decision 2), so it ships a real
  // editor as well.
  { id: "upsertsource", label: "Write to source", icon: Save },
  // HEL-1109 (design.md D1) — three ops, three OP_TYPES entries, no group
  // field: HEL-1136 moves grouping to a backend-owned field.
  { id: "convertformat", label: "Convert format", icon: Repeat2 },
  { id: "analyzewithai", label: "Analyze with AI", icon: Sparkles },
  { id: "generatetext", label: "Generate text", icon: PenLine },
];

// HEL-1136 (design.md Decision 7) — the step palette's label/description/group/order all come
// from the backend catalog (`GET /api/pipeline-step-catalog`) now; icons cannot cross the wire
// (`OpType.icon` is a `LucideIcon` component reference), so this is the one presentation-only
// lookup that stays client-side. NOT the forbidden client-side group mapping the ticket's owner
// ruling forbids — this maps a kind to a glyph, never a kind to a category. Derived from OP_TYPES'
// existing icon choices so every icon a user already recognizes stays unchanged.
export const STEP_ICONS: Record<string, LucideIcon> = Object.fromEntries(
  OP_TYPES.map((op) => [op.id, op.icon]),
);

/** A kind with no entry in `STEP_ICONS` (e.g. a newly registered kind the catalog already
 *  returns but this map hasn't been updated for yet) falls back to this glyph rather than
 *  failing to render — `StepPalette` never refuses to show an authorable catalog entry for want
 *  of an icon. */
export const DEFAULT_STEP_ICON: LucideIcon = HelpCircle;
