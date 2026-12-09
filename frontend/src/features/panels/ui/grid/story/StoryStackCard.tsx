// POC: a story drawn as ONE card in a single-column stack: the signed-in phone stack (`MobilePanelStack`) and the public
// share viewer's stacked list. The title once, then the members in `planStory` order, each at the stack's full width.
// No arrangement menu and no fullscreen (a phone card has neither); `media-left`/`media-right` cannot fit a phone column,
// so they fall back to `stack`, while `overlay` keeps the title on the image. What each member slot holds is the
// caller's: the phone stack mounts its own per-panel body (data, pull-to-refresh) and opens a member's detail view on a
// tap; the share list mounts the public body. Heights follow the stack's own per-panel rules (`.story-card--stack`).

import React, { useId, useMemo } from "react";

import type { ImagePanel as ImagePanelModel, Panel } from "../../../types/panel";
import { getPanelCardStyle } from "../../PanelCard";
import type { StoryGroup } from "./storyGroups";
import { metricLabel, StoryLayout } from "./StoryLayout";
import {
  effectiveStoryArrangement,
  planStory,
  type StoryArrangement,
  type StoryRole,
} from "./storyPlan";
import "./StoryPanelCard.css";

/** The arrangement a stack card can draw: `media-left`/`media-right` need two columns, so they become `stack`. */
export function stackArrangement(arrangement: StoryArrangement): StoryArrangement {
  return arrangement === "media-left" || arrangement === "media-right" ? "stack" : arrangement;
}

interface StoryStackCardProps {
  group: StoryGroup;
  /** Members in `group.memberIds` order. */
  members: Panel[];
  roles: Map<string, StoryRole>;
  /** The preferred arrangement (the signed-in viewer's stored choice; the share view passes the role default). */
  arrangement: StoryArrangement;
  /** Needed only with `applyAppearance` (a user-picked colour resolves per theme). */
  theme?: "dark" | "light";
  /** The member's body (no title: the story's title is the only one). */
  renderBody: (panel: Panel) => React.ReactNode;
  /** Trailing controls of a member's own row (the phone stack's provenance trigger). */
  renderMemberActions?: (panel: Panel) => React.ReactNode;
  /** A tap on a member (or an image member). */
  onMemberActivate?: (panelId: string, event: React.MouseEvent<HTMLElement>) => void;
  /** Whether metric labels may read the authenticated Output-meta cache (the share view passes false). */
  labelMetrics?: boolean;
  className?: string;
  headingLevel?: "h2" | "h3";
  style?: React.CSSProperties;
  /** Colour the card from the first member's appearance (the share list's rows use the plain surface: false). */
  applyAppearance?: boolean;
}

export function StoryStackCard({
  group,
  members,
  roles,
  arrangement: preferred,
  theme = "dark",
  renderBody,
  renderMemberActions,
  onMemberActivate,
  labelMetrics = true,
  className,
  headingLevel = "h3",
  style: extraStyle,
  applyAppearance = true,
}: StoryStackCardProps) {
  const titleId = useId();
  const byId = new Map(members.map((m) => [m.id, m]));
  const plan = planStory(
    group.readingOrderIds.map((id) => ({ id, role: roles.get(id) ?? "other" })),
  );
  const arrangement = stackArrangement(effectiveStoryArrangement(preferred, plan.arrangements));
  const media = plan.media
    .map((id) => byId.get(id))
    .filter((m): m is ImagePanelModel => m?.type === "image");
  const titleOnMedia = arrangement === "overlay" && media.length > 0;
  const appearanceStyle = useMemo(
    () => (applyAppearance ? getPanelCardStyle(members[0].appearance, theme) : undefined),
    [applyAppearance, members, theme],
  );
  const Heading = headingLevel;

  return (
    <article
      className={`panel-grid-card story-card story-card--stack${className ? ` ${className}` : ""}`}
      data-story-key={group.key}
      data-arrangement={arrangement}
      data-title-on-media={titleOnMedia ? "" : undefined}
      data-has-media={media.length > 0 ? "" : undefined}
      aria-labelledby={titleId}
      role="region"
      style={{ ...appearanceStyle, ...extraStyle }}
    >
      <div className="story-card__content">
        {titleOnMedia ? null : (
          <div className="panel-grid-card__top story-card__top">
            <div className="panel-grid-card__title-area">
              <Heading id={titleId} className="panel-grid-card__title" title={group.title}>
                {group.title}
              </Heading>
            </div>
          </div>
        )}
        <StoryLayout
          sections={plan.sections}
          media={media}
          byId={byId}
          roles={roles}
          arrangement={arrangement}
          title={group.title}
          mediaTitleId={titleOnMedia ? titleId : undefined}
          onMediaActivate={
            onMemberActivate ? (panel, event) => onMemberActivate(panel.id, event) : undefined
          }
          renderMember={(panel, role) => {
            const label =
              labelMetrics && role === "metric" ? metricLabel(panel, group.title) : null;
            const actions = renderMemberActions?.(panel) ?? null;
            return (
              <section
                className="story-card__member"
                data-story-member={panel.id}
                data-role={role}
                data-panel-type={panel.type}
                onClick={
                  onMemberActivate ? (event) => onMemberActivate(panel.id, event) : undefined
                }
              >
                {label || actions ? (
                  <div className="story-card__member-head">
                    {label ? <p className="eyebrow story-card__metric-label">{label}</p> : <span />}
                    {actions}
                  </div>
                ) : null}
                {renderBody(panel)}
              </section>
            );
          }}
        />
      </div>
    </article>
  );
}
