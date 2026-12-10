// POC: a story's fullscreen view. The same `Modal size="full"` + `panel-fullscreen-overlay` dialog a single panel's
// Fullscreen opens (`PanelFullscreenOverlay`): Escape, backdrop and the close button dismiss it, focus is trapped
// inside and returned to the control that opened it. Inside: the story title once (the dialog's heading), then the
// members by the story's own plan and arrangement (`StoryLayout`), at full size. Each member slot here is empty: the
// member's grid body (`StoryMemberBody`, which owns its data) portals its full-size view into it.

import { useCallback, useRef } from "react";

import "../../PanelFullscreenOverlay.css";
import { Modal } from "../../../../../shared/ui/Modal";
import type { ImagePanel as ImagePanelModel, Panel } from "../../../types/panel";
import { metricLabel, StoryLayout } from "./StoryLayout";
import type { StoryArrangement, StoryRole, StorySection } from "./storyPlan";

interface StoryFullscreenProps {
  open: boolean;
  onClose: () => void;
  title: string;
  memberCount: number;
  sections: StorySection[];
  media: ImagePanelModel[];
  byId: Map<string, Panel>;
  roles: Map<string, StoryRole>;
  arrangement: StoryArrangement;
  /** A stored group: the same bands as its card (headline above, supporting row and detail below). */
  rolePlacement?: boolean;
  /** Called with each member's slot element when it mounts, and with null when it unmounts. */
  onSlot: (panelId: string, element: HTMLElement | null) => void;
}

export function StoryFullscreen({
  open,
  onClose,
  title,
  memberCount,
  sections,
  media,
  byId,
  roles,
  arrangement,
  rolePlacement = false,
  onSlot,
}: StoryFullscreenProps) {
  // One stable ref callback per member, so a re-render never detaches and re-attaches a slot.
  const slotRefs = useRef(new Map<string, (element: HTMLElement | null) => void>());
  const slotRef = useCallback(
    (panelId: string) => {
      let ref = slotRefs.current.get(panelId);
      if (!ref) {
        ref = (element) => onSlot(panelId, element);
        slotRefs.current.set(panelId, ref);
      }
      return ref;
    },
    [onSlot],
  );

  return (
    <Modal
      open={open}
      onClose={onClose}
      size="full"
      className="panel-fullscreen-overlay story-fullscreen"
      title={title}
      description={<span className="eyebrow">Story · {memberCount} panels</span>}
      ariaLabel={`${title} fullscreen`}
    >
      {/* Gated on `open` like `PanelFullscreenOverlay`'s body: a closed view mounts no slots, so no member renders a
          second, hidden full-size body. */}
      {open ? (
        <div className="panel-fullscreen-overlay__body">
          <div
            className="story-card story-card--full"
            data-arrangement={arrangement}
            data-has-media={media.length > 0 ? "" : undefined}
          >
            <StoryLayout
              rolePlacement={rolePlacement}
              sections={sections}
              media={media}
              byId={byId}
              roles={roles}
              arrangement={arrangement}
              title={title}
              mediaTitleId={undefined}
              renderMember={(panel, role) => {
                const label = role === "metric" ? metricLabel(panel, title) : null;
                return (
                  <section
                    className="story-card__member"
                    data-story-member={panel.id}
                    data-role={role}
                  >
                    {label ? <p className="eyebrow story-card__metric-label">{label}</p> : null}
                    <div className="story-full__slot" ref={slotRef(panel.id)} />
                  </section>
                );
              }}
            />
          </div>
        </div>
      ) : null}
    </Modal>
  );
}
