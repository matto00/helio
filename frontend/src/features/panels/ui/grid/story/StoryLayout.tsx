// POC: a story's members laid out by its `planStory` plan: the media column (images), then the metric strip and the
// members below it (a chart + table pair on one row). Drawn twice from the same plan and arrangement: inside the grid
// card (`StoryPanelCard`) and, at full size, inside the story's fullscreen view (`StoryFullscreen`). What each member
// slot holds is the caller's (`renderMember`), so the layout is the same in both places.

import React, { useEffect, useReducer } from "react";

import { useJoinsDashboardReads } from "../../../hooks/dashboardReads";
import { fetchOutputMeta, getOutputMetaCached } from "../../../state/outputMetaCache";
import { getOutputId } from "../../../state/panelNarrowing";
import { panelDisplayTitle } from "../../../panelDisplayTitle";
import type { ImagePanel as ImagePanelModel, Panel } from "../../../types/panel";
import { ImagePanel } from "../../ImagePanel";
import { normalizeStoryTitle } from "./storyGroups";
import "./StoryBands.css";
import { storyRole, type StoryArrangement, type StoryRole, type StorySection } from "./storyPlan";

/** Each member's role. An Output panel's role needs its Output kind: read from the shared meta cache, and fetched
 *  (deduped by the cache) for any member not loaded yet, re-rendering once they arrive. */
export function useStoryRoles(members: Panel[]): Map<string, StoryRole> {
  const [, bump] = useReducer((n: number) => n + 1, 0);
  const join = useJoinsDashboardReads();
  useEffect(() => {
    const missing = members
      .map(getOutputId)
      .filter((id): id is string => id !== null && getOutputMetaCached(id) === undefined);
    if (missing.length === 0) return;
    let cancelled = false;
    void Promise.allSettled(missing.map((id) => fetchOutputMeta(id, { join }))).then(() => {
      if (!cancelled) bump();
    });
    return () => {
      cancelled = true;
    };
  }, [members, join]);
  return storyRolesFrom(members, (m) => {
    const outputId = getOutputId(m);
    return outputId ? getOutputMetaCached(outputId)?.kind : undefined;
  });
}

/** Each member's role from an Output-kind lookup (unknown kind: "other"). The public share view passes the kinds its
 *  members' own public output-meta reads reported, so it never touches the authenticated meta cache. */
export function storyRolesFrom(
  members: readonly Panel[],
  kindOf: (panel: Panel) => string | undefined,
): Map<string, StoryRole> {
  return new Map(members.map((m) => [m.id, storyRole(m, kindOf(m))]));
}

/** A metric member names its Output (its panel title is the story's), unless that name is just the story title again. */
export function metricLabel(panel: Panel, storyTitle: string): string | null {
  const outputId = getOutputId(panel);
  const name = outputId ? getOutputMetaCached(outputId)?.name?.trim() : undefined;
  if (!name || normalizeStoryTitle(name) === normalizeStoryTitle(storyTitle)) return null;
  return name;
}

/** A member's accessible name inside a story, where every member carries the same title: "Revenue chart". */
export function storyMemberName(panel: Panel, role: StoryRole): string {
  const title = panelDisplayTitle(panel.title);
  return role === "other" ? title : `${title} ${role}`;
}

function sectionKey(section: StorySection): string {
  switch (section.kind) {
    case "metrics":
      return `metrics:${section.ids[0]}`;
    case "pair":
      return `pair:${section.chart}`;
    case "member":
      return section.id;
    case "supporting":
      return `supporting:${section.ids[0]}`;
  }
}

export type RenderStoryMember = (panel: Panel, role: StoryRole) => React.ReactNode;

function StorySectionView({
  section,
  byId,
  roles,
  renderMember,
}: {
  section: StorySection;
  byId: Map<string, Panel>;
  roles: Map<string, StoryRole>;
  renderMember: RenderStoryMember;
}) {
  const member = (id: string) => {
    const panel = byId.get(id);
    return panel ? (
      <React.Fragment key={id}>{renderMember(panel, roles.get(id) ?? "other")}</React.Fragment>
    ) : null;
  };
  switch (section.kind) {
    case "metrics":
      return <div className="story-card__metrics">{section.ids.map(member)}</div>;
    case "pair":
      return (
        <div className="story-card__pair">
          {member(section.chart)}
          {member(section.table)}
        </div>
      );
    case "member":
      return member(section.id);
    case "supporting":
      return <div className="story-card__supporting">{section.ids.map(member)}</div>;
  }
}

/** A stored group's sections by band (design D6): the headline strip above everything, the main band (hero beside or
 *  over the body), then the supporting row and the detail, each full width. The plan's order is kept inside a band. */
function splitBands(sections: StorySection[]): {
  top: StorySection[];
  main: StorySection[];
  bottom: StorySection[];
} {
  const isBottom = (s: StorySection) =>
    s.kind === "supporting" || (s.kind === "member" && s.role === "table");
  return {
    top: sections.filter((s) => s.kind === "metrics"),
    main: sections.filter((s) => s.kind !== "metrics" && !isBottom(s)),
    bottom: sections.filter(isBottom),
  };
}

function StoryMedia({
  panel,
  arrangement,
  title,
  titleId,
  onActivate,
}: {
  panel: ImagePanelModel;
  arrangement: StoryArrangement;
  title: string;
  onActivate?: (panel: Panel, event: React.MouseEvent<HTMLElement>) => void;
  /** Set only where the title sits on this image (the card's `overlay`); the fullscreen view titles itself. */
  titleId: string | undefined;
}) {
  const caption = panel.config.caption?.trim() || null;
  const overlay = arrangement === "overlay";
  return (
    <figure
      className="story-card__figure"
      data-story-media={panel.id}
      onClick={onActivate ? (event) => onActivate(panel, event) : undefined}
    >
      <ImagePanel
        imageUrl={panel.config.imageUrl || null}
        imageFit="cover"
        caption={overlay ? null : caption}
      />
      {overlay && (titleId || caption) ? (
        <figcaption className="story-card__scrim">
          {titleId ? (
            <h3 id={titleId} className="story-card__overlay-title">
              {title}
            </h3>
          ) : null}
          {caption ? <p className="story-card__overlay-caption">{caption}</p> : null}
        </figcaption>
      ) : null}
    </figure>
  );
}

export function StoryLayout({
  sections,
  media,
  byId,
  roles,
  arrangement,
  title,
  mediaTitleId,
  renderMember,
  onMediaActivate,
  rolePlacement = false,
}: {
  /** A stored group: members are placed in bands by role (headline above the hero, supporting row and detail below). */
  rolePlacement?: boolean;
  sections: StorySection[];
  media: ImagePanelModel[];
  byId: Map<string, Panel>;
  roles: Map<string, StoryRole>;
  arrangement: StoryArrangement;
  title: string;
  /** The heading id when the title sits on the first image; undefined otherwise. */
  mediaTitleId: string | undefined;
  renderMember: RenderStoryMember;
  /** A click on an image member (the phone stack opens that member's detail view). */
  onMediaActivate?: (panel: Panel, event: React.MouseEvent<HTMLElement>) => void;
}) {
  const bands = rolePlacement
    ? splitBands(sections)
    : { top: [] as StorySection[], main: sections, bottom: [] as StorySection[] };
  const view = (list: StorySection[]) =>
    list.map((section) => (
      <StorySectionView
        key={sectionKey(section)}
        section={section}
        byId={byId}
        roles={roles}
        renderMember={renderMember}
      />
    ));
  const layout = (
    <div className="story-card__layout">
      {media.length > 0 ? (
        <div className="story-card__media">
          {media.map((m, index) => (
            <StoryMedia
              key={m.id}
              panel={m}
              arrangement={arrangement}
              title={title}
              titleId={index === 0 ? mediaTitleId : undefined}
              onActivate={onMediaActivate}
            />
          ))}
        </div>
      ) : null}
      {bands.main.length > 0 ? <div className="story-card__body">{view(bands.main)}</div> : null}
    </div>
  );
  if (!rolePlacement) return layout;
  return (
    <div className="story-card__bands">
      {bands.top.length > 0 ? <div className="story-card__band">{view(bands.top)}</div> : null}
      {media.length > 0 || bands.main.length > 0 ? layout : null}
      {bands.bottom.length > 0 ? (
        <div className="story-card__band">{view(bands.bottom)}</div>
      ) : null}
    </div>
  );
}
