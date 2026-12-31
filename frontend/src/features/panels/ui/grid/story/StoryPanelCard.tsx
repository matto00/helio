// POC: the composite "story" panel drawn in view mode for adjacent panels that share a title (see `storyGroups.ts`).
// One region with the shared title, the members' bodies (no per-member headers) laid out by the chosen arrangement,
// and one footer with the newest "updated" stamp. The composite never scrolls: it measures its content and reports the
// exact grid height it needs (`onHeight`); a member with unbounded content scrolls inside its own capped slot. Header
// actions: the arrangement menu and Fullscreen, which opens the story at full size (`StoryFullscreen`); a click on the
// card opens it too. Each member's refresh, menu and own fullscreen are inside that view. The edit menu belongs to
// individual panels, which are back as themselves in edit mode.

import React, { useCallback, useId, useLayoutEffect, useMemo, useRef, useState } from "react";
import { GripVertical, Maximize2 } from "lucide-react";

import { ActionsMenu, type ActionsMenuItem } from "../../../../../shared/chrome/ActionsMenu";
import { IconButton } from "../../../../../shared/ui/IconButton";
import { ICON_SIZE } from "../../../../../shared/ui/iconSize";
import type { ImagePanel as ImagePanelModel, Panel } from "../../../types/panel";
import { getPanelCardStyle } from "../../PanelCard";
import { PanelLiveBadge } from "../../PanelLiveBadge";
import { gridUnitsForHeight, type StoryGroup } from "./storyGroups";
import { StoryFullscreen } from "./StoryFullscreen";
import { metricLabel, StoryLayout, storyMemberName, useStoryRoles } from "./StoryLayout";
import { StoryMemberBody } from "./StoryMemberBody";
import { effectiveStoryArrangement, planStory, type StoryArrangement } from "./storyPlan";
import {
  resolveStoredArrangement,
  storedGroupStoryRoles,
  storedGroupSupporting,
} from "./storedGroups";
import { getOutputMetaCached } from "../../../state/outputMetaCache";
import { getOutputId } from "../../../state/panelNarrowing";
import { updatePanelGroup } from "../../../state/panelGroupThunks";
import { useAppDispatch } from "../../../../../hooks/reduxHooks";
import { useCanEditPanels } from "../../../../dashboards/state/dashboardAccessContext";
import { STORY_ARRANGEMENT_LABELS, useStoryArrangement } from "./storyPrefs";
import "./StoryPanelCard.css";

interface StoryPanelCardProps {
  group: StoryGroup;
  /** Members in `group.memberIds` order. */
  members: Panel[];
  dashboardId: string;
  theme: "dark" | "light";
  rowHeight: number;
  marginY: number;
  /** Reports the exact grid height the content needs (see `useStoryLayout.reportHeight`). */
  onHeight: (key: string, units: number) => void;
  /** Layout edit mode: the story is one block at its members' stored box. It gets the drag handle, a menu that opens each
   *  member's own editor (where a rename takes it out of the story), and no fullscreen or arrangement menu. */
  editing?: boolean;
  /** Opens a member's own detail editor (edit mode). */
  onEditMember?: (panelId: string) => void;
}

/** Measures the content wrapper (whose height never depends on the card's height) plus the card's padding and border,
 *  and reports it as exact grid units on every content size change. */
export function useReportHeight(
  cardRef: React.RefObject<HTMLElement | null>,
  contentRef: React.RefObject<HTMLElement | null>,
  key: string,
  rowHeight: number,
  marginY: number,
  onHeight: (key: string, units: number) => void,
) {
  useLayoutEffect(() => {
    const card = cardRef.current;
    const content = contentRef.current;
    if (!card || !content) return;
    const measure = () => {
      const cs = getComputedStyle(card);
      const px = (value: string) => parseFloat(value) || 0;
      const chrome =
        px(cs.paddingTop) + px(cs.paddingBottom) + px(cs.borderTopWidth) + px(cs.borderBottomWidth);
      // Sub-pixel height (offsetHeight rounds): `gridUnitsForHeight` rounds the total UP, so nothing is clipped.
      const contentPx = content.getBoundingClientRect().height;
      if (contentPx > 0) onHeight(key, gridUnitsForHeight(contentPx + chrome, rowHeight, marginY));
    };
    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(measure);
    observer.observe(content);
    return () => observer.disconnect();
  }, [cardRef, contentRef, key, rowHeight, marginY, onHeight]);
}

export const StoryPanelCard = React.memo(function StoryPanelCard({
  group,
  members,
  dashboardId,
  theme,
  rowHeight,
  marginY,
  onHeight,
  editing = false,
  onEditMember,
}: StoryPanelCardProps) {
  const titleId = useId();
  const cardRef = useRef<HTMLElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  // Every group reports its content height in view AND edit mode: edit mode draws it content-fit (D5), never clipped.
  useReportHeight(cardRef, contentRef, group.key, rowHeight, marginY, onHeight);
  const [localArrangement, setLocalArrangement] = useStoryArrangement(
    dashboardId,
    group.normalizedTitle,
  );
  const dispatch = useAppDispatch();
  const canEditPanels = useCanEditPanels();
  const stored = group.stored;
  const kindRoles = useStoryRoles(members);
  // A stored group's roles are the stored role, else the ticket's default for the member's kind. Placement is by role
  // (design D6); the config order only breaks ties inside a role. `kindRoles` is read for its re-render once an Output
  // kind has loaded.
  const outputKindOf = useCallback(
    (id: string) => {
      const outputId = getOutputId(members.find((m) => m.id === id) as Panel);
      return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
    },
    [members],
  );
  const roles = useMemo(
    () => (stored ? storedGroupStoryRoles(members, stored.roles, outputKindOf) : kindRoles),
    // `kindRoles` is listed so the roles recompute once an Output kind has loaded.
    [stored, members, outputKindOf, kindRoles],
  );
  const byId = new Map(members.map((m) => [m.id, m]));
  const plan = planStory(
    group.readingOrderIds.map((id) => ({ id, role: roles.get(id) ?? "other" })),
    stored
      ? {
          supporting: storedGroupSupporting(members, stored.roles, outputKindOf),
          pairs: false,
        }
      : {},
  );
  const storedArrangement: StoryArrangement = stored
    ? resolveStoredArrangement(stored.arrangement, plan.media.length > 0, stored.lgColumns)
    : localArrangement;
  const arrangement = effectiveStoryArrangement(storedArrangement, plan.arrangements);
  const [arrangementError, setArrangementError] = useState<string | null>(null);
  const setArrangement = useCallback(
    (next: StoryArrangement) => {
      if (!stored) return setLocalArrangement(next);
      // A stored group keeps its arrangement on the server (members are untouched: no layout flush needed). A refused
      // write leaves the stored arrangement, so the card keeps drawing the previous one and says why.
      setArrangementError(null);
      void dispatch(
        updatePanelGroup({
          dashboardId,
          panelId: stored.panel.id,
          config: { arrangement: next },
        }),
      ).then((result) => {
        if (updatePanelGroup.rejected.match(result)) {
          setArrangementError(result.payload ?? "Failed to change the arrangement.");
        }
      });
    },
    [stored, setLocalArrangement, dispatch, dashboardId],
  );
  const media = plan.media
    .map((id) => byId.get(id))
    .filter((m): m is ImagePanelModel => m?.type === "image");
  // The first member's appearance colours the composite (a user-picked surface/text colour still applies).
  const style = useMemo(() => getPanelCardStyle(members[0].appearance, theme), [members, theme]);
  const newest = members.reduce(
    (max, m) => (m.meta.lastUpdated > max ? m.meta.lastUpdated : max),
    members[0].meta.lastUpdated,
  );
  // Only arrangements that apply to this content; the current one carries a check mark (no disabled item, no tooltip).
  const menuItems: ActionsMenuItem[] = plan.arrangements.map((value) => {
    const label = STORY_ARRANGEMENT_LABELS[value];
    const current = value === arrangement;
    return {
      label: current ? `\u2713 ${label}` : label,
      ariaLabel: current ? `${label} (current arrangement)` : label,
      onClick: () => setArrangement(value),
    };
  });
  // Overlay puts the title on the image; without an image it stays in the header.
  const titleOnMedia = arrangement === "overlay" && media.length > 0;

  // Fullscreen: open/close, and each member's slot in the open view (its body portals its full-size view there).
  const [fullOpen, setFullOpen] = useState(false);
  const [slots, setSlots] = useState<ReadonlyMap<string, HTMLElement>>(() => new Map());
  const onSlot = useCallback((panelId: string, element: HTMLElement | null) => {
    setSlots((prev) => {
      if ((prev.get(panelId) ?? null) === element) return prev;
      const next = new Map(prev);
      if (element) next.set(panelId, element);
      else next.delete(panelId);
      return next;
    });
  }, []);
  const expandRef = useRef<HTMLButtonElement>(null);
  const openFull = useCallback(() => setFullOpen(true), []);
  const closeFull = useCallback(() => setFullOpen(false), []);
  // A click on the card opens it, like a click on a single panel opens its view, except on a control or a chart (a
  // chart click selects a data point). Focus moves to the Fullscreen button first, so closing returns focus to the card.
  const handleCardClick = useCallback(
    (e: React.MouseEvent<HTMLElement>) => {
      if (editing) return;
      const target = e.target as Element;
      // The dialogs (this story's fullscreen, a member's own views) are DOM children of the card: clicks inside them bubble here.
      if (target.closest("dialog, button, input, select, textarea, a, canvas, [role='menu']"))
        return;
      if ((window.getSelection()?.toString() ?? "") !== "") return;
      expandRef.current?.focus({ preventScroll: true });
      setFullOpen(true);
    },
    [editing],
  );
  // Edit mode: each member's own editor (title, appearance, delete). Grouping is by title, so renaming one there is how
  // a member leaves the story.
  const editItems: ActionsMenuItem[] = [
    ...(stored
      ? [
          {
            label: "Edit group…",
            onClick: () => onEditMember?.(stored.panel.id),
          } as ActionsMenuItem,
        ]
      : []),
    ...members.map((m) => ({
      label: `Edit ${storyMemberName(m, roles.get(m.id) ?? "other")}…`,
      onClick: () => onEditMember?.(m.id),
    })),
  ];

  return (
    <article
      ref={cardRef}
      className="panel-grid-card story-card"
      data-story-key={group.key}
      data-arrangement={arrangement}
      data-title-on-media={titleOnMedia ? "" : undefined}
      data-has-media={media.length > 0 ? "" : undefined}
      data-editing={editing ? "" : undefined}
      aria-labelledby={titleId}
      role="region"
      style={style}
      onClick={handleCardClick}
    >
      <div ref={contentRef} className="story-card__content">
        <div className="panel-grid-card__top story-card__top">
          <div className="panel-grid-card__title-area">
            {titleOnMedia ? null : (
              <h3 id={titleId} className="panel-grid-card__title" title={group.title}>
                {group.title}
              </h3>
            )}
          </div>
          <div className="panel-grid-card__actions">
            {editing ? (
              <>
                {onEditMember ? (
                  <ActionsMenu label={`${group.title} group actions`} items={editItems} />
                ) : null}
                <button
                  type="button"
                  className="panel-grid-card__handle"
                  aria-label={`Move ${group.title} ${stored ? "group" : "story"}`}
                  title={`Move ${group.title} ${stored ? "group" : "story"}`}
                >
                  <GripVertical aria-hidden="true" size={ICON_SIZE.sm} />
                </button>
              </>
            ) : (
              <>
                <IconButton
                  ref={expandRef}
                  icon={<Maximize2 aria-hidden="true" size={ICON_SIZE.sm} />}
                  variant="secondary"
                  size="xs"
                  className="panel-grid-card__fullscreen-btn"
                  aria-label={`Fullscreen ${group.title}`}
                  title="Fullscreen"
                  onClick={openFull}
                />
                {menuItems.length > 1 && (!stored || canEditPanels) ? (
                  <ActionsMenu label={`${group.title} arrangement`} items={menuItems} />
                ) : null}
              </>
            )}
          </div>
        </div>
        {arrangementError ? (
          <p role="alert" className="story-card__error">
            {arrangementError}
          </p>
        ) : null}
        <StoryLayout
          rolePlacement={stored !== undefined}
          sections={plan.sections}
          media={media}
          byId={byId}
          roles={roles}
          arrangement={arrangement}
          title={group.title}
          mediaTitleId={titleOnMedia ? titleId : undefined}
          renderMember={(panel, role) => {
            const label = role === "metric" ? metricLabel(panel, group.title) : null;
            return (
              <section
                className="story-card__member"
                data-story-member={panel.id}
                data-role={role}
                // A stored group's text slot can scroll inside itself (a long markdown member): focusable, so the
                // keyboard can scroll it.
                {...(stored && role === "text"
                  ? { tabIndex: 0, "aria-label": storyMemberName(panel, role) }
                  : {})}
              >
                {label ? <p className="eyebrow story-card__metric-label">{label}</p> : null}
                <PanelLiveBadge panel={panel} />
                <StoryMemberBody
                  panel={panel}
                  name={storyMemberName(panel, role)}
                  fullSlot={fullOpen ? slots.get(panel.id) : undefined}
                />
              </section>
            );
          }}
        />
        <div className="panel-grid-card__footer">
          <span className="panel-grid-card__type-badge">
            {stored ? "Group" : "Story"} · {members.length} panels
          </span>
          {editing ? (
            <span className="story-card__edit-hint">
              {stored
                ? "Edit group to add or remove panels"
                : "Rename a panel to take it out of the story"}
            </span>
          ) : (
            <span>Updated {new Date(newest).toLocaleDateString()}</span>
          )}
        </div>
      </div>
      <StoryFullscreen
        open={fullOpen}
        onClose={closeFull}
        title={group.title}
        memberCount={members.length}
        sections={plan.sections}
        media={media}
        byId={byId}
        roles={roles}
        arrangement={arrangement}
        rolePlacement={stored !== undefined}
        onSlot={onSlot}
      />
    </article>
  );
});
