import type { ReactNode } from "react";

import type { EmptyStateCta } from "../ui/EmptyState";

export interface SidebarItem {
  id: string;
  name: string;
  /** Optional secondary line rendered under the name (e.g. the Type Registry's
   * "Pipeline: <name>" provenance). Registry-specific — other sections that
   * reuse this component leave it unset and render name-only. The list filter
   * matches on `name` only, never the subtitle. */
  subtitle?: string;
}

export interface SidebarItemListProps {
  heading: string;
  items: SidebarItem[];
  error?: string | null;
  /** Build the route to navigate to for a given item. Provide this OR `onSelect`,
   * not both — `onSelect` takes precedence when both are set. */
  toHref?: (item: SidebarItem) => string;
  /** Dispatch a local selection (e.g. Redux setSelectedSourceId) instead of
   * navigating to a route. Renders item rows as buttons so the URL stays put. */
  onSelect?: (item: SidebarItem) => void;
  /** Id of the currently-active item — drives the highlight and active-dot. */
  activeId?: string | null;
  /** Optional placeholder when the list is empty and not loading. */
  emptyText?: string;
  /** Icon to show in the sidebar empty-state hero — a rendered icon element
   *  (e.g. a `lucide-react` icon). */
  emptyIcon?: ReactNode;
  /** Secondary description shown below the title in the sidebar empty-state. */
  emptyDescription?: string;
  /** If provided, renders a "+" button in the header that triggers onAdd. */
  onAdd?: () => void;
  /** HEL-548 D4a — an empty-state CTA consumed ONLY by `renderEmpty()`'s
   *  no-data branch (never its filtered branch, which always offers "Clear
   *  filter"). Distinct from `onAdd`: `onAdd` ALSO renders a persistent "+"
   *  in the section header, which is wrong for a section with no create
   *  action of its own (e.g. Data Types — types exist only via pipelines).
   *  Falls back to `onAdd` when unset, so the four existing call sites are
   *  unaffected. */
  emptyCta?: EmptyStateCta;
  /** Accessible label for the "+" button (defaults to "Add <heading>"). */
  addLabel?: string;
  /** If provided, an ellipsis menu is rendered per row with a Delete action.
   * Selecting Delete swaps the row for an inline Confirm/Cancel pair *below*
   * the item so confirmation buttons don't get squeezed beside narrow rows. */
  onDelete?: (item: SidebarItem) => void | Promise<void>;
  /** Optional dependency warning shown (as an alert) above the Confirm/Cancel
   * pair while a delete is pending confirmation. Return `null` for no warning. */
  deleteWarning?: (item: SidebarItem) => string | null;
  /** Optional caller-owned notice (e.g. a refused-delete conflict, HEL-989) rendered between the
   *  filter and the list, so it stays visible whatever the filter shows. */
  notice?: ReactNode;
  /** Optional per-item badge rendered inline next to the item's name (e.g. the
   * Type Registry's unstructured-type indicator). Registry-specific — other
   * sections that reuse this component should leave it unset. */
  renderBadge?: (item: SidebarItem) => ReactNode;
  /** Optional per-row action rendered as a SIBLING of the row's own
   * selectable button/link — the same position `ActionsMenu` renders in,
   * just gated on this prop instead of `onDelete` (e.g. the chat section's
   * pin/unpin toggle, HEL-664 design.md D3). A genuine sibling element, not
   * nested inside the row's own `<button>`: unlike `renderBadge` (which
   * renders *inside* that button), a clickable control here needs no
   * `stopPropagation()` to keep its click from also firing `onSelect`.
   * Additive and backward-compatible — existing callers that don't pass it
   * are unaffected. The second `helpers` argument is likewise additive
   * (HEL-693 design.md D2): existing single-argument callers compile and
   * behave unchanged; a caller that wants inline rename (see `onRename`
   * below) wires a row action's `onClick` to `helpers.startRename()`. */
  renderRowAction?: (item: SidebarItem, helpers: { startRename: () => void }) => ReactNode;
  /** Opt-in inline rename (HEL-693 design.md D2). When provided, the row that
   * `helpers.startRename()` (see `renderRowAction`) was called for swaps into
   * an editable text input pre-filled with the current name — a full-row
   * swap, not a squeezed-in confirm panel (design.md D3). Enter commits the
   * trimmed value by calling this with the new name; Escape and blur cancel
   * without calling it. A trimmed value identical to `item.name` also cancels
   * without calling it (design.md D4 — a no-op rename should not touch
   * `updatedAt`). While the returned promise is pending the input is
   * disabled; on resolve the row exits edit mode; on reject it stays in edit
   * mode and shows the rejection's message as a `role="alert"` line below the
   * row (design.md D5) — callers should reject with a human-readable message
   * (e.g. `dispatch(thunk(...)).unwrap()`, which rejects with the thunk's
   * `rejectValue`). */
  onRename?: (item: SidebarItem, name: string) => Promise<void>;
  /** True while this section's own initial fetch has not yet resolved with any
   *  items. Computed by the call site (design.md D11) rather than inferred
   *  from `status === "idle"` inside this shared component: a mount effect
   *  runs after paint, so an in-flight-only gate would paint the empty
   *  state one frame before the skeleton, but this component is reused
   *  across sections whose `idle` isn't always followed by a dispatch (e.g.
   *  the assistant section's fetch is skipped outright on the free tier) —
   *  only the call site that owns the dispatch decision knows which is
   *  which. Drives the `SidebarRowsSkeleton` branch in place of
   *  `status === "loading"` alone. */
  initialLoad: boolean;
  /** Row shape for the initial-load skeleton — `stacked` for sections whose
   *  resolved rows carry a subtitle (design.md D9). Defaults to `flat`. */
  rowShape?: "flat" | "stacked";
  /** HEL-1574: the context-list header already names the section, so the eyebrow is not rendered a second time. The
   *  "+" add action keeps its place in the header row. */
  hideHeading?: boolean;
}
