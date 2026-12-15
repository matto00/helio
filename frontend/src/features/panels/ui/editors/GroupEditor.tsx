// HEL-2028: the stored-group editor in the panel detail modal. Add, remove and reorder members, set each member's role
// and the group's arrangement; shows the server's 400 message and any hero warning. A membership change first flushes a
// staged layout (`flushLayout`) so the write never races a drag, then adopts the server's layout (see `panelGroupThunks`).

import { forwardRef, useEffect, useId, useImperativeHandle, useMemo, useState } from "react";

import { ArrowDown, ArrowUp, X } from "lucide-react";

import { IconButton } from "../../../../shared/ui/IconButton";
import { ICON_SIZE } from "../../../../shared/ui/iconSize";
import { useToast } from "../../../toasts/hooks/useToast";
import { InlineError } from "../../../../shared/chrome/InlineError";
import { Select } from "../../../../shared/ui/index";
import { useAppDispatch, useAppSelector } from "../../../../hooks/reduxHooks";
import {
  GROUP_MAX_MEMBERS,
  eligibleForGroup,
  moveMember,
  sameMembers,
  setMemberRole,
} from "../../state/groupEditorModel";
import { updatePanelGroup } from "../../state/panelGroupThunks";
import type { GroupPanel } from "../../types/panel";
import type { GroupArrangement, GroupMember, GroupRole } from "../../types/panelConfigs";
import { panelKindLabel } from "../../state/groupEditorModel";
import { panelDisplayTitle } from "../../panelDisplayTitle";
import "../GroupPanels.css";
import type { DirtyChangeCallback, PanelEditorHandle } from "./editorTypes";

const ROLE_OPTIONS: Array<{ value: string; label: string }> = [
  { value: "", label: "Automatic" },
  { value: "hero", label: "Hero" },
  { value: "headline", label: "Headline" },
  { value: "body", label: "Body" },
  { value: "detail", label: "Detail" },
  { value: "supporting", label: "Supporting" },
];

const ARRANGEMENT_OPTIONS: Array<{ value: GroupArrangement; label: string }> = [
  { value: "auto", label: "Automatic" },
  { value: "stack", label: "Stack" },
  { value: "media-left", label: "Media left" },
  { value: "media-right", label: "Media right" },
  { value: "overlay", label: "Overlay" },
];

interface GroupEditorProps {
  panel: GroupPanel;
  onDirtyChange: DirtyChangeCallback;
}

export const GroupEditor = forwardRef<PanelEditorHandle, GroupEditorProps>(function GroupEditor(
  { panel, onDirtyChange },
  ref,
) {
  const dispatch = useAppDispatch();
  const allPanels = useAppSelector((state) => state.panels.items);
  const initialMembers = panel.config.members;
  const initialArrangement = panel.config.arrangement;
  const [members, setMembers] = useState<GroupMember[]>(initialMembers);
  const [arrangement, setArrangement] = useState<GroupArrangement>(initialArrangement);
  const [saveError, setSaveError] = useState<string | null>(null);
  const [warnings, setWarnings] = useState<string[]>([]);
  const addId = useId();
  const { push: pushToast } = useToast();

  const titleOf = useMemo(
    () => new Map(allPanels.map((p) => [p.id, panelDisplayTitle(p.title)])),
    [allPanels],
  );
  const kindOf = useMemo(
    () => new Map(allPanels.map((p) => [p.id, panelKindLabel(p)])),
    [allPanels],
  );
  const candidates = useMemo(() => {
    const own = new Set(members.map((m) => m.panelId));
    return eligibleForGroup(allPanels, panel.id).filter((p) => !own.has(p.id));
  }, [allPanels, members, panel.id]);

  const membersDirty = !sameMembers(members, initialMembers);
  const dirty = membersDirty || arrangement !== initialArrangement;
  useEffect(() => {
    onDirtyChange(dirty);
  }, [dirty, onDirtyChange]);

  useImperativeHandle(
    ref,
    () => ({
      reset: () => {
        setMembers(initialMembers);
        setArrangement(initialArrangement);
        setSaveError(null);
        setWarnings([]);
      },
      save: async () => {
        if (!dirty) return { ok: true };
        const result = await dispatch(
          updatePanelGroup({
            dashboardId: panel.dashboardId,
            panelId: panel.id,
            config: {
              ...(membersDirty ? { members } : {}),
              ...(arrangement !== initialArrangement ? { arrangement } : {}),
            },
          }),
        );
        if (updatePanelGroup.fulfilled.match(result)) {
          setSaveError(null);
          const saved = result.payload.warnings ?? [];
          setWarnings(saved);
          // The modal returns to view mode after a save and this editor unmounts, so a warning is also a toast.
          for (const message of saved) pushToast({ variant: "warning", message });
          return { ok: true };
        }
        const error = result.payload ?? "Failed to save the group.";
        setSaveError(error);
        return { ok: false, error };
      },
    }),
    [
      arrangement,
      dirty,
      dispatch,
      pushToast,
      initialArrangement,
      initialMembers,
      members,
      membersDirty,
      panel.dashboardId,
      panel.id,
    ],
  );

  return (
    <>
      <h3 className="panel-detail-modal__edit-section-heading">Group</h3>
      <div className="panel-detail-modal__data-section">
        <p className="panel-detail-modal__data-label">
          Panels in this group ({members.length} of {GROUP_MAX_MEMBERS} at most)
        </p>
        <ul className="group-editor__members" aria-label="Group members">
          {members.map((m, index) => (
            <li key={m.panelId} className="group-editor__member">
              <span className="group-editor__member-title">
                {titleOf.get(m.panelId) ?? "Missing panel"}
              </span>
              <span className="group-step__kind">{kindOf.get(m.panelId) ?? ""}</span>
              <Select
                ariaLabel={`Role of ${titleOf.get(m.panelId) ?? "member"}`}
                value={m.role ?? ""}
                options={ROLE_OPTIONS}
                onChange={(v) =>
                  setMembers((prev) =>
                    setMemberRole(prev, m.panelId, v === "" ? undefined : (v as GroupRole)),
                  )
                }
              />
              <IconButton
                icon={<ArrowUp aria-hidden="true" size={ICON_SIZE.sm} />}
                variant="secondary"
                size="xs"
                aria-label={`Move ${titleOf.get(m.panelId) ?? "member"} up`}
                disabled={index === 0}
                onClick={() => setMembers((prev) => moveMember(prev, index, -1))}
              />
              <IconButton
                icon={<ArrowDown aria-hidden="true" size={ICON_SIZE.sm} />}
                variant="secondary"
                size="xs"
                aria-label={`Move ${titleOf.get(m.panelId) ?? "member"} down`}
                disabled={index === members.length - 1}
                onClick={() => setMembers((prev) => moveMember(prev, index, 1))}
              />
              <IconButton
                icon={<X aria-hidden="true" size={ICON_SIZE.sm} />}
                variant="danger"
                size="xs"
                aria-label={`Remove ${titleOf.get(m.panelId) ?? "member"} from the group`}
                onClick={() => setMembers((prev) => prev.filter((x) => x.panelId !== m.panelId))}
              />
            </li>
          ))}
        </ul>
      </div>
      <div className="panel-detail-modal__data-section">
        <label className="panel-detail-modal__data-label" htmlFor={addId}>
          Add a panel
        </label>
        <Select
          id={addId}
          ariaLabel="Add a panel to the group"
          value=""
          placeholder={candidates.length === 0 ? "No panels available" : "Choose a panel…"}
          disabled={candidates.length === 0 || members.length >= GROUP_MAX_MEMBERS}
          options={candidates.map((p) => ({
            value: p.id,
            label: `${panelDisplayTitle(p.title)} (${panelKindLabel(p)})`,
          }))}
          onChange={(id) => setMembers((prev) => [...prev, { panelId: id }])}
        />
      </div>
      <div className="panel-detail-modal__data-section">
        <p className="panel-detail-modal__data-label">Arrangement</p>
        <Select
          ariaLabel="Group arrangement"
          value={arrangement}
          options={ARRANGEMENT_OPTIONS}
          onChange={(v) => setArrangement(v as GroupArrangement)}
        />
      </div>
      {warnings.map((w) => (
        <p key={w} className="panel-detail-modal__field-hint" role="status">
          {w}
        </p>
      ))}
      <InlineError error={saveError} />
    </>
  );
});
