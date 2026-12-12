import { useRef, useState, type ChangeEvent } from "react";

import { InlineError } from "../../../shared/chrome/InlineError";
import { SegmentedRadioGroup, type SegmentedOption } from "../../../shared/ui/SegmentedRadioGroup";
import { uploadPanelImage } from "../../panels/services/panelService";
import { uploadImageUrl } from "../../../theme/dashboardCanvasImage";
import type { CanvasImageFit } from "../types/dashboard";

// HEL-2083 D6: the image controls of the dashboard appearance editor: upload, a preview, Cover / Contain. Presentational:
// the editor owns the draft. Only the dashboard OWNER can attach an upload (the server rule, D2, enforces it); an editor
// grantee keeps the stored image but gets this line instead of the upload control, so the UI avoids a guaranteed `400`.

export interface ImageDraft {
  uploadId: string | null;
  fit: CanvasImageFit;
}

const FITS: readonly SegmentedOption<CanvasImageFit>[] = [
  { value: "cover", label: "Cover" },
  { value: "contain", label: "Contain" },
];

const ACCEPTED_EXTENSIONS = ".png,.jpg,.jpeg,.gif,.webp";

export const IMAGE_OWNER_ONLY_COPY = "Only the dashboard owner can change the background image.";

export function DashboardImageBackgroundEditor({
  draft,
  onChange,
  canUpload,
}: {
  draft: ImageDraft;
  onChange: (draft: ImageDraft) => void;
  canUpload: boolean;
}) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [isUploading, setIsUploading] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);

  async function handleFileChange(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) return;
    setIsUploading(true);
    setUploadError(null);
    try {
      const result = await uploadPanelImage(file);
      onChange({ ...draft, uploadId: result.id });
    } catch {
      setUploadError("Upload failed. Please choose a different image.");
    } finally {
      setIsUploading(false);
    }
  }

  return (
    <div className="dashboard-appearance-editor__image">
      {draft.uploadId === null ? null : (
        <img
          className="dashboard-appearance-editor__image-preview"
          src={uploadImageUrl(draft.uploadId)}
          alt="Background preview"
        />
      )}
      {canUpload ? (
        <>
          <input
            ref={inputRef}
            type="file"
            className="dashboard-appearance-editor__image-input"
            accept={ACCEPTED_EXTENSIONS}
            onChange={handleFileChange}
            aria-label="Upload background image"
          />
          <button
            type="button"
            className="cmd-btn"
            onClick={() => inputRef.current?.click()}
            disabled={isUploading}
          >
            {isUploading
              ? "Uploading…"
              : draft.uploadId === null
                ? "Upload image"
                : "Replace image"}
          </button>
          <InlineError error={uploadError} />
        </>
      ) : (
        <p className="dashboard-appearance-editor__image-note">{IMAGE_OWNER_ONLY_COPY}</p>
      )}
      <SegmentedRadioGroup
        label="Background image fit"
        options={FITS}
        value={draft.fit}
        onChange={(fit) => onChange({ ...draft, fit })}
      />
    </div>
  );
}
