// POC (story panels) on the public share viewer: a story (adjacent panels sharing a title, `computeStoryGroups`) drawn
// as one READ-ONLY card. Two shapes, matching the viewer's two layouts: `PublicStoryGridCard` is one static item of the
// read-only grid (>= 768px), sized to its exact content height like the signed-in composite; `PublicStoryListItem` is one
// row of the stacked list. Neither has an arrangement menu, fullscreen or refresh, and neither reads or writes
// localStorage: the arrangement is always the role-default plan (`stack`), because the owner's choice lives only in the
// owner's own browser. Members render through `PublicPanelBody`, so each fetches exactly what that panel fetched as a
// single card (its public output-meta and rows); a member's Output kind, which orders the story, is reported by that
// same read instead of being fetched again.

import { useCallback, useId, useMemo, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";

import { getOutputId, isOutputPanel } from "../../panels/state/panelNarrowing";
import { ProvenanceTrigger } from "../../panels/provenance/ProvenanceTrigger";
import type { ImagePanel as ImagePanelModel, Panel } from "../../panels/types/panel";
import type { StoryGroup } from "../../panels/ui/grid/story/storyGroups";
import { StoryLayout, storyRolesFrom } from "../../panels/ui/grid/story/StoryLayout";
import { useReportHeight } from "../../panels/ui/grid/story/StoryPanelCard";
import { planStory, type StoryRole } from "../../panels/ui/grid/story/storyPlan";
import { StoryStackCard } from "../../panels/ui/grid/story/StoryStackCard";
import { PublicPanelBody } from "./PublicPanelBody";
import "../../panels/ui/grid/story/StoryPanelCard.css";

/** Members' roles from the Output kinds their own public bodies report (unknown until reported: "other"). */
function usePublicStoryRoles(
  members: Panel[],
): [Map<string, StoryRole>, (panelId: string, kind: string) => void] {
  const [kinds, setKinds] = useState<ReadonlyMap<string, string>>(() => new Map());
  const report = useCallback((panelId: string, kind: string) => {
    setKinds((prev) => {
      if (prev.get(panelId) === kind) return prev;
      const next = new Map(prev);
      next.set(panelId, kind);
      return next;
    });
  }, []);
  const roles = useMemo(
    () => storyRolesFrom(members, (m) => (getOutputId(m) ? kinds.get(m.id) : undefined)),
    [members, kinds],
  );
  return [roles, report];
}

/**
 * Keeps each member's body mounted ONCE for the story's lifetime. A story's sections depend on its members' Output kinds,
 * which arrive with those members' own reads, so the section a member sits in changes once (e.g. `member` -> `pair`);
 * rendered in place, that would remount the body and repeat its public output-meta and rows requests. Instead each body
 * is portalled into a host element owned here, and the host is MOVED into whichever slot the current layout draws (a
 * plain DOM move, no React remount).
 */
function useStableMemberHosts(
  members: Panel[],
  renderBody: (panel: Panel) => ReactNode,
): { slot: (panel: Panel) => ReactNode; portals: ReactNode } {
  const idsKey = members.map((m) => m.id).join("|");
  // One host per member id, created once per member set (a story's members are fixed for its key).
  const hosts = useMemo(
    () =>
      new Map(
        idsKey.split("|").map((id) => {
          const host = document.createElement("div");
          host.className = "story-card__member-host";
          return [id, host] as const;
        }),
      ),
    [idsKey],
  );
  return {
    slot: (panel) => {
      const host = hosts.get(panel.id);
      return (
        <div
          className="story-card__member-slot"
          ref={(el) => {
            if (el && host && host.parentElement !== el) el.appendChild(host);
          }}
        />
      );
    },
    portals: members.map((panel) => {
      const host = hosts.get(panel.id);
      return host ? (
        <PortalInto key={panel.id} host={host}>
          {renderBody(panel)}
        </PortalInto>
      ) : null;
    }),
  };
}

function PortalInto({ host, children }: { host: HTMLElement; children: ReactNode }) {
  return createPortal(children, host);
}

interface PublicStoryProps {
  group: StoryGroup;
  /** Members in `group.memberIds` order. */
  members: Panel[];
  dashboardId: string;
  token: string;
}

function MemberProvenance({
  panel,
  dashboardId,
  token,
}: {
  panel: Panel;
  dashboardId: string;
  token: string;
}) {
  if (!isOutputPanel(panel)) return null;
  return (
    <ProvenanceTrigger
      panelId={panel.id}
      panelTitle={panel.title}
      outputId={panel.config.outputId}
      variant="public"
      dashboardId={dashboardId}
      token={token}
    />
  );
}

/** One row of the share viewer's stacked list. */
export function PublicStoryListItem({ group, members, dashboardId, token }: PublicStoryProps) {
  const [roles, report] = usePublicStoryRoles(members);
  const { slot, portals } = useStableMemberHosts(members, (panel) => (
    <PublicPanelBody panel={panel} dashboardId={dashboardId} token={token} onOutputKind={report} />
  ));
  return (
    <li className="public-dashboard-viewer__panel-row public-dashboard-viewer__panel-row--story">
      {portals}
      <StoryStackCard
        group={group}
        members={members}
        roles={roles}
        arrangement="stack"
        headingLevel="h2"
        applyAppearance={false}
        labelMetrics={false}
        className="public-dashboard-viewer__story"
        renderBody={slot}
        renderMemberActions={(panel) => (
          <MemberProvenance panel={panel} dashboardId={dashboardId} token={token} />
        )}
      />
    </li>
  );
}

/** One static item of the share viewer's read-only grid. Reports its exact content height in grid units (`onHeight`) so
 *  the grid sizes the item to it and re-flows the panels under it, as the signed-in composite does. */
export function PublicStoryGridCard({
  group,
  members,
  dashboardId,
  token,
  rowHeight,
  marginY,
  onHeight,
}: PublicStoryProps & {
  rowHeight: number;
  marginY: number;
  onHeight: (key: string, units: number) => void;
}) {
  const titleId = useId();
  const cardRef = useRef<HTMLElement>(null);
  const contentRef = useRef<HTMLDivElement>(null);
  useReportHeight(cardRef, contentRef, group.key, rowHeight, marginY, onHeight);
  const [roles, report] = usePublicStoryRoles(members);
  const { slot, portals } = useStableMemberHosts(members, (panel) => (
    <PublicPanelBody panel={panel} dashboardId={dashboardId} token={token} onOutputKind={report} />
  ));
  const byId = new Map(members.map((m) => [m.id, m]));
  const plan = planStory(
    group.readingOrderIds.map((id) => ({ id, role: roles.get(id) ?? "other" })),
  );
  const media = plan.media
    .map((id) => byId.get(id))
    .filter((m): m is ImagePanelModel => m?.type === "image");

  return (
    <article
      ref={cardRef}
      className="panel-grid-card story-card public-dashboard-viewer__card"
      data-story-key={group.key}
      data-arrangement="stack"
      data-has-media={media.length > 0 ? "" : undefined}
      aria-labelledby={titleId}
      role="region"
    >
      <div ref={contentRef} className="story-card__content">
        <div className="panel-grid-card__top story-card__top">
          <div className="panel-grid-card__title-area">
            <h2 id={titleId} className="panel-grid-card__title" title={group.title}>
              {group.title}
            </h2>
          </div>
        </div>
        <StoryLayout
          sections={plan.sections}
          media={media}
          byId={byId}
          roles={roles}
          arrangement="stack"
          title={group.title}
          mediaTitleId={undefined}
          renderMember={(panel, role) => (
            <section
              className="story-card__member"
              data-story-member={panel.id}
              data-role={role}
              data-panel-type={panel.type}
            >
              {isOutputPanel(panel) ? (
                <div className="story-card__member-head">
                  <span />
                  <MemberProvenance panel={panel} dashboardId={dashboardId} token={token} />
                </div>
              ) : null}
              {slot(panel)}
            </section>
          )}
        />
      </div>
      {portals}
    </article>
  );
}
