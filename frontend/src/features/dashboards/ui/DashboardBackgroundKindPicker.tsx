import { useRef, type KeyboardEvent } from "react";

import { SegmentedRadioGroup, type SegmentedOption } from "../../../shared/ui/SegmentedRadioGroup";
import { CANVAS_TEXTURES, type CanvasTexture } from "../types/dashboard";
import type { EditorKind } from "../../../theme/dashboardCanvas";

// HEL-2029 D7: the kind picker of the dashboard appearance editor (Default / Color / Gradient / Texture / Image) and the texture
// chooser. Presentational: the editor owns the draft.

const KINDS: readonly SegmentedOption<EditorKind>[] = [
  { value: "default", label: "Default" },
  { value: "color", label: "Color" },
  { value: "gradient", label: "Gradient" },
  { value: "texture", label: "Texture" },
  { value: "image", label: "Image" },
];

const TEXTURE_LABELS: Record<CanvasTexture, string> = { grain: "Grain", paper: "Paper" };

export function DashboardBackgroundKindPicker({
  kind,
  onChange,
  showImage = true,
}: {
  kind: EditorKind;
  onChange: (kind: EditorKind) => void;
  /** HEL-2083 D6: false for an editor grantee on a dashboard with no image (they could only get a `400`). */
  showImage?: boolean;
}) {
  const options = showImage ? KINDS : KINDS.filter((option) => option.value !== "image");
  return (
    <div className="dashboard-appearance-editor__kinds">
      <SegmentedRadioGroup
        label="Dashboard background kind"
        options={options}
        value={kind}
        onChange={onChange}
      />
    </div>
  );
}

/** The texture chooser: a radiogroup of tile swatches (the HEL-2030 `CanvasStylePicker` pattern). Each swatch's tile is
 *  painted by the same rules that paint the dashboard canvas (`app/App.dashboardCanvas.css`, keyed by `data-texture`). */
export function DashboardTextureChooser({
  texture,
  onChange,
}: {
  texture: CanvasTexture;
  onChange: (texture: CanvasTexture) => void;
}) {
  const refs = useRef<Array<HTMLButtonElement | null>>([]);

  function onKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    const step =
      event.key === "ArrowRight" || event.key === "ArrowDown"
        ? 1
        : event.key === "ArrowLeft" || event.key === "ArrowUp"
          ? -1
          : 0;
    if (step === 0) return;
    event.preventDefault();
    const next = (index + step + CANVAS_TEXTURES.length) % CANVAS_TEXTURES.length;
    onChange(CANVAS_TEXTURES[next]);
    refs.current[next]?.focus();
  }

  return (
    <div className="dashboard-texture-swatches" role="radiogroup" aria-label="Dashboard texture">
      {CANVAS_TEXTURES.map((entry, index) => {
        const selected = entry === texture;
        return (
          <button
            key={entry}
            ref={(node) => {
              refs.current[index] = node;
            }}
            type="button"
            role="radio"
            aria-checked={selected}
            tabIndex={selected ? 0 : -1}
            className={`dashboard-texture-swatch${selected ? " dashboard-texture-swatch--selected" : ""}`}
            onClick={() => onChange(entry)}
            onKeyDown={(event) => onKeyDown(event, index)}
          >
            <span
              className="dashboard-texture-swatch__tile"
              data-texture={entry}
              aria-hidden="true"
            />
            <span className="dashboard-texture-swatch__label">{TEXTURE_LABELS[entry]}</span>
          </button>
        );
      })}
    </div>
  );
}
