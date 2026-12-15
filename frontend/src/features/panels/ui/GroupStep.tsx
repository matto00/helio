// HEL-2028: the "Group" entry's second step in the add-panel picker: a title and 2 to 8 panels of this dashboard that
// are not already in a group. Creating a group moves those panels into it (they leave the grid), so a staged layout
// change is flushed first, and the server's layout echo is adopted by `createPanel`.

import { useMemo, useState } from "react";
import { ArrowLeft, Layers } from "lucide-react";

import { Modal } from "../../../shared/ui/Modal";
import { IconButton } from "../../../shared/ui/IconButton";
import { TextField } from "../../../shared/ui/TextField";
import { EmptyState } from "../../../shared/ui/EmptyState";
import { ICON_SIZE } from "../../../shared/ui/iconSize";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import {
  GROUP_MAX_MEMBERS,
  GROUP_MIN_MEMBERS,
  eligibleForGroup,
  panelKindLabel,
} from "../state/groupEditorModel";
import { LAYOUT_FLUSH_FAILED_MESSAGE, flushLayoutNow } from "../state/layoutFlushRegistry";
import { createPanel } from "../state/panelThunks";
import { panelDisplayTitle } from "../panelDisplayTitle";
import "./GroupPanels.css";
import type { Panel } from "../types/panel";

interface GroupStepProps {
  dashboardId: string;
  panels: Panel[];
  onBack: () => void;
  onClose: () => void;
}

export function GroupStep({ dashboardId, panels, onBack, onClose }: GroupStepProps) {
  const dispatch = useAppDispatch();
  const eligible = useMemo(() => eligibleForGroup(panels), [panels]);
  const [title, setTitle] = useState("");
  const [picked, setPicked] = useState<string[]>([]);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const toggle = (id: string) =>
    setPicked((prev) =>
      prev.includes(id)
        ? prev.filter((x) => x !== id)
        : prev.length >= GROUP_MAX_MEMBERS
          ? prev
          : [...prev, id],
    );
  const ready = picked.length >= GROUP_MIN_MEMBERS && !isSubmitting;

  async function create() {
    if (!ready) return;
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      if ((await flushLayoutNow()) === "failed") {
        setIsSubmitting(false);
        setSubmitError(LAYOUT_FLUSH_FAILED_MESSAGE);
        return;
      }
      await dispatch(
        createPanel({
          dashboardId,
          type: "group",
          title: title.trim() === "" ? "Group" : title.trim(),
          config: { members: picked.map((panelId) => ({ panelId })), arrangement: "auto" },
        }),
      ).unwrap();
      onClose();
    } catch {
      setIsSubmitting(false);
      setSubmitError("Failed to create the group. Please try again.");
    }
  }

  return (
    <Modal
      open
      size="lg"
      title="Create a group"
      ariaLabel="Create a group"
      onClose={onClose}
      className="output-picker"
    >
      <div className="output-picker__inner">
        <div className="output-picker__dataset-step-header">
          <IconButton
            icon={<ArrowLeft size={16} />}
            aria-label="Back"
            onClick={onBack}
            variant="ghost"
          />
          <TextField
            className="output-picker__search"
            placeholder="Group title"
            aria-label="Group title"
            value={title}
            onChange={(e) => setTitle(e.target.value)}
          />
        </div>
        {submitError ? (
          <p className="output-picker__status output-picker__status--error" role="alert">
            {submitError}
          </p>
        ) : null}
        {eligible.length < GROUP_MIN_MEMBERS ? (
          <EmptyState
            icon={<Layers size={ICON_SIZE.lg} />}
            title="Not enough panels"
            description="A group needs at least two panels that are not already in a group."
          />
        ) : (
          <ul className="group-step__list" aria-label="Panels to group">
            {eligible.map((p) => (
              <li key={p.id}>
                <label className="group-step__row">
                  <input
                    type="checkbox"
                    checked={picked.includes(p.id)}
                    onChange={() => toggle(p.id)}
                  />
                  <span className="group-step__title">{panelDisplayTitle(p.title)}</span>
                  <span className="group-step__kind">{panelKindLabel(p)}</span>
                </label>
              </li>
            ))}
          </ul>
        )}
        <button
          type="button"
          className="cmd-btn cmd-btn--primary group-step__create"
          disabled={!ready}
          onClick={() => void create()}
        >
          Create group ({picked.length} of {GROUP_MIN_MEMBERS} to {GROUP_MAX_MEMBERS})
        </button>
      </div>
    </Modal>
  );
}
