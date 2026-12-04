import { Plus, SearchX, X } from "lucide-react";

import type { KeyboardEvent } from "react";
import { useEffect, useRef, useState } from "react";
import { NavLink } from "react-router-dom";

import "../../features/dashboards/ui/DashboardList.css";
import { ActionsMenu } from "./ActionsMenu";
import { SidebarRowsSkeleton } from "./SidebarRowsSkeleton";
import { StatusMessage } from "./StatusMessage";
import { renderItemText, slugifyHeading } from "./sidebarItemListText";
import type { SidebarItem, SidebarItemListProps } from "./sidebarItemListTypes";
import { EmptyState } from "../ui/EmptyState";
import { IconButton } from "../ui/IconButton";
import { TextField } from "../ui/TextField";

export type { SidebarItem } from "./sidebarItemListTypes";

export function SidebarItemList({
  heading,
  items,
  error,
  toHref,
  onSelect,
  activeId,
  emptyText,
  emptyIcon,
  emptyDescription,
  onAdd,
  emptyCta,
  addLabel,
  onDelete,
  deleteWarning,
  notice,
  renderBadge,
  renderRowAction,
  onRename,
  initialLoad,
  rowShape = "flat",
  hideHeading = false,
}: SidebarItemListProps) {
  const [filterQuery, setFilterQuery] = useState("");
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameValue, setRenameValue] = useState("");
  const [renameInvalid, setRenameInvalid] = useState(false);
  const [renameStatus, setRenameStatus] = useState<"idle" | "saving">("idle");
  const [renameError, setRenameError] = useState<string | null>(null);
  const renameInputRef = useRef<HTMLInputElement>(null);
  const normalizedQuery = filterQuery.toLowerCase().trim();
  const filtered =
    normalizedQuery.length === 0
      ? items
      : items.filter((item) => item.name.toLowerCase().includes(normalizedQuery));

  // Auto-focus + select-all on entering edit mode (design.md D3), and again
  // after a failed save re-enables the input (evaluator Change Request 1,
  // HEL-693 cycle 2): a failed save keeps the same `renamingId` but flips
  // `renameStatus` back to "idle", so `renameStatus` is a dependency too —
  // otherwise a keyboard-only user is stranded on `<body>` with no way to
  // Escape/retype without a mouse. Deliberately an effect rather than a
  // direct `.focus()` call in `commitRename`'s catch block: React batches
  // `setRenameStatus`, so the DOM element is still `disabled` (unfocusable)
  // at the point that call would run — an effect is guaranteed to run only
  // after React has committed the re-enabled input.
  //
  // `{ preventScroll: true }` (skeptic Change Request 1, final-gate round 1):
  // the row being renamed was just clicked, so it's already the vertically
  // in-view row — the only reason `.focus()` would trigger a scroll here is
  // the horizontal overflow the `DashboardList.css` grid-track fix (see that
  // file's `.dashboard-list__items` comment) now resolves at the root. This
  // is defense-in-depth on top of that CSS fix, not a replacement for it:
  // it stops the browser's default "scroll the focus target into view"
  // behavior outright, so even an edge case the width fix doesn't fully
  // anticipate can no longer scroll the input's end into view and hide its
  // start from the user.
  useEffect(() => {
    if (renamingId !== null && renameStatus === "idle") {
      renameInputRef.current?.focus({ preventScroll: true });
      renameInputRef.current?.select();
    }
  }, [renamingId, renameStatus]);

  function startRename(item: SidebarItem) {
    setConfirmDeleteId(null);
    setRenamingId(item.id);
    setRenameValue(item.name);
    setRenameInvalid(false);
    setRenameStatus("idle");
    setRenameError(null);
  }

  function cancelRename() {
    setRenamingId(null);
    setRenameValue("");
    setRenameInvalid(false);
    setRenameStatus("idle");
    setRenameError(null);
  }

  async function commitRename(item: SidebarItem) {
    const trimmed = renameValue.trim();
    if (trimmed.length === 0) {
      // Blank-after-trim never saves (design.md D4) — stay in edit mode so
      // the user can fix it or Escape out.
      setRenameInvalid(true);
      return;
    }
    if (trimmed === item.name) {
      // No-op rename — exit without a PATCH (design.md D4).
      cancelRename();
      return;
    }
    setRenameStatus("saving");
    setRenameError(null);
    try {
      await onRename?.(item, trimmed);
      cancelRename();
    } catch (err) {
      setRenameStatus("idle");
      // RTK's `dispatch(thunk(...)).unwrap()` (the documented `onRename` shape, design.md D5)
      // throws the thunk's string `rejectValue` directly, not an `Error` — so a plain string
      // must be checked first or the server's message is silently dropped in favor of the
      // generic fallback below.
      setRenameError(
        typeof err === "string" ? err : err instanceof Error ? err.message : "Failed to rename.",
      );
    }
  }

  function handleRenameKeyDown(event: KeyboardEvent<HTMLInputElement>, item: SidebarItem) {
    if (event.key === "Enter") {
      event.preventDefault();
      void commitRename(item);
    } else if (event.key === "Escape") {
      event.preventDefault();
      cancelRename();
    }
  }

  function renderEmpty() {
    if (normalizedQuery.length > 0) {
      // HEL-548 D3/6.2 — filter-to-zero is its own state, shared by all five
      // sections that reuse this component: distinct icon/title from the
      // no-data branch below, names the query, offers only "Clear filter"
      // (never the section's create action, which does not resolve a query
      // that matched nothing).
      return (
        <EmptyState
          variant="sidebar"
          icon={<SearchX />}
          title="No matches"
          description={`No ${heading.toLowerCase()} match "${filterQuery.trim()}".`}
          cta={{
            label: "Clear filter",
            onClick: () => setFilterQuery(""),
          }}
        />
      );
    }
    if (emptyIcon !== undefined) {
      // HEL-548 D4a — emptyCta (no persistent header "+") wins when set;
      // falls back to onAdd (the pre-existing four call sites' shape) when
      // unset, so this branch is unchanged for all of them.
      const cta =
        emptyCta ??
        (onAdd !== undefined
          ? {
              label: addLabel ?? `Add ${heading.toLowerCase().replace(/s$/, "")}`,
              // Skeptic final-gate round 1 CR1 — without this, the fallback CTA
              // rendered bare while the explicit `emptyCta` path (Data Types) and
              // `DashboardList`'s own `EmptyState` both carry a leading `Plus`,
              // so the same action (e.g. "New pipeline") showed a glyph on the
              // main-surface CTA but not the sidebar one, simultaneously on one
              // screen — exactly the "same action, two glyphs" defect class D8
              // exists to remove. Lands on all five sidebar sections that reuse
              // this fallback (Metrics/Assistant included, a uniformity gain);
              // touches no `emptyIcon`, so D8's Metrics/Assistant hero exclusion
              // is unaffected.
              icon: <Plus />,
              onClick: onAdd,
            }
          : undefined);
      return (
        <EmptyState
          variant="sidebar"
          icon={emptyIcon}
          title={emptyText ?? `No ${heading.toLowerCase()} yet`}
          description={emptyDescription ?? ""}
          cta={cta}
        />
      );
    }
    return (
      <p className="dashboard-list__status">{emptyText ?? `No ${heading.toLowerCase()} yet`}</p>
    );
  }

  return (
    <section className="dashboard-list" aria-label={heading.toLowerCase()}>
      <header className="dashboard-list__header">
        {hideHeading ? <span /> : <h2 className="eyebrow">{heading}</h2>}
        {onAdd !== undefined ? (
          <div className="dashboard-list__header-actions">
            <IconButton
              icon="+"
              variant="secondary"
              size="xs"
              aria-label={addLabel ?? `Add ${heading.toLowerCase().replace(/s$/, "")}`}
              onClick={onAdd}
            />
          </div>
        ) : null}
      </header>
      <div className="dashboard-list__filter">
        <div className="dashboard-list__filter-wrapper">
          <TextField
            id={`sidebar-filter-${slugifyHeading(heading)}`}
            className="dashboard-list__filter-input"
            type="text"
            value={filterQuery}
            onChange={(event) => setFilterQuery(event.target.value)}
            placeholder="Search..."
            aria-label={`Filter ${heading.toLowerCase()} by name`}
          />
          {filterQuery.length > 0 ? (
            <button
              type="button"
              className="dashboard-list__filter-clear"
              aria-label="Clear filter"
              title="Clear filter"
              onClick={() => setFilterQuery("")}
            >
              <X aria-hidden="true" />
            </button>
          ) : null}
        </div>
      </div>
      {notice}
      {initialLoad ? (
        // HEL-528 design.md D3/D4/D9/D11 — shape-matched skeleton rows in place
        // of a bare loading text line; gated on the call site's own initial-load
        // determination (not inferred from `status` here), so a refetch with
        // items already present keeps rendering them instead of flashing back
        // to placeholders.
        <SidebarRowsSkeleton rowShape={rowShape} ariaLabel={`Loading ${heading.toLowerCase()}…`} />
      ) : error ? (
        <StatusMessage status="failed" message={error} />
      ) : filtered.length === 0 ? (
        renderEmpty()
      ) : (
        <ul className="dashboard-list__items">
          {filtered.map((item) => {
            const isActive = item.id === activeId;
            const className = isActive
              ? "dashboard-list__button dashboard-list__button--active"
              : "dashboard-list__button";
            const activeLabel = heading.toLowerCase().replace(/s$/, "");
            const isConfirmingDelete = confirmDeleteId === item.id;
            const isRenaming = renamingId === item.id;
            return (
              <li key={item.id} className="dashboard-list__item dashboard-list__item--row">
                <div className="dashboard-list__item-row">
                  {isRenaming ? (
                    // Full-row swap (design.md D3) — the selectable button/NavLink and row
                    // actions are replaced, not squeezed alongside, while renaming.
                    <div className="dashboard-list__row-rename">
                      <TextField
                        ref={renameInputRef}
                        className="dashboard-list__row-rename-input"
                        type="text"
                        value={renameValue}
                        disabled={renameStatus === "saving"}
                        aria-label={`Rename ${item.name}`}
                        aria-invalid={renameInvalid ? true : undefined}
                        onChange={(event) => {
                          setRenameValue(event.target.value);
                          setRenameInvalid(false);
                        }}
                        onKeyDown={(event) => handleRenameKeyDown(event, item)}
                        onBlur={() => {
                          // Disabling the input while a save is in flight blurs it (a disabled
                          // element can't hold focus) — that's not a user-initiated blur, so it
                          // must not cancel the in-flight rename (design.md D5).
                          if (renameStatus === "saving") return;
                          cancelRename();
                        }}
                      />
                    </div>
                  ) : (
                    <>
                      {onSelect !== undefined ? (
                        <button
                          type="button"
                          className={
                            item.subtitle !== undefined
                              ? `${className} dashboard-list__button--stacked`
                              : className
                          }
                          aria-pressed={isActive}
                          onClick={() => onSelect(item)}
                        >
                          {renderItemText(item, renderBadge)}
                          {isActive ? (
                            <span
                              className="dashboard-list__active-dot"
                              aria-label={`Active ${activeLabel}`}
                            />
                          ) : null}
                        </button>
                      ) : toHref !== undefined ? (
                        <NavLink
                          to={toHref(item)}
                          className={({ isActive: routeActive }) => {
                            const base =
                              routeActive || isActive ? className : "dashboard-list__button";
                            return item.subtitle !== undefined
                              ? `${base} dashboard-list__button--stacked`
                              : base;
                          }}
                          end
                        >
                          {renderItemText(item, renderBadge)}
                          {isActive ? (
                            <span
                              className="dashboard-list__active-dot"
                              aria-label={`Active ${activeLabel}`}
                            />
                          ) : null}
                        </NavLink>
                      ) : null}
                      {renderRowAction !== undefined ? (
                        <span className="dashboard-list__row-action">
                          {renderRowAction(item, { startRename: () => startRename(item) })}
                        </span>
                      ) : null}
                      {onDelete !== undefined && !isConfirmingDelete ? (
                        <ActionsMenu
                          label={`${item.name} actions`}
                          items={[
                            {
                              label: "Delete",
                              onClick: () => setConfirmDeleteId(item.id),
                              danger: true,
                            },
                          ]}
                        />
                      ) : null}
                    </>
                  )}
                </div>
                {isRenaming && renameError !== null ? (
                  <p className="dashboard-list__row-rename-error" role="alert">
                    {renameError}
                  </p>
                ) : null}
                {isConfirmingDelete ? (
                  <div className="dashboard-list__delete-confirm-row">
                    {(() => {
                      const warning = deleteWarning?.(item) ?? null;
                      return warning !== null ? (
                        <p className="dashboard-list__delete-warning" role="alert">
                          {warning}
                        </p>
                      ) : null;
                    })()}
                    <div className="dashboard-list__delete-confirm-actions">
                      <button
                        type="button"
                        className="dashboard-list__delete-confirm-btn"
                        aria-label={`Confirm delete ${item.name}`}
                        onClick={() => {
                          void onDelete?.(item);
                          setConfirmDeleteId(null);
                        }}
                      >
                        Confirm
                      </button>
                      <button
                        type="button"
                        className="dashboard-list__delete-cancel-btn"
                        onClick={() => setConfirmDeleteId(null)}
                      >
                        Cancel
                      </button>
                    </div>
                  </div>
                ) : null}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
