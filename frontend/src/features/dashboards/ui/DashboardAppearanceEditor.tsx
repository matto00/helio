import {
  type FormEvent,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { createPortal } from "react-dom";

import { updateDashboardAppearance } from "../state/dashboardsSlice";
import { useAppDispatch } from "../../../hooks/reduxHooks";
import { usePortalPopover, type PortalPopoverPos } from "../../../hooks/usePortalPopover";
import { fitPanelVertically, readBottomInset, VIEWPORT_MARGIN } from "../../../shared/ui/panelFit";
import { useTheme } from "../../../theme/ThemeProvider";
import { defaultDashboardAppearance, getDashboardBgContrastRatio } from "../../../theme/appearance";
import { DASHBOARD_GRADIENT_PRESETS } from "../../../theme/theme";
import { DashboardColorFields } from "./DashboardColorFields";
import { deriveEditorKind, type EditorKind } from "../../../theme/dashboardCanvas";
import type { CanvasTexture, Dashboard, DashboardAppearance } from "../types/dashboard";
import {
  DashboardBackgroundKindPicker,
  DashboardTextureChooser,
} from "./DashboardBackgroundKindPicker";
import { DashboardGradientEditor, type GradientDraft } from "./DashboardGradientEditor";
import { DashboardImageBackgroundEditor, type ImageDraft } from "./DashboardImageBackgroundEditor";
import { APPEARANCE_UPDATE_FALLBACK } from "../state/dashboardsThunks";
import "../../../shared/chrome/Popover.css";
import "./DashboardAppearanceEditor.css";
import { InlineError } from "../../../shared/chrome/InlineError";
import { IconButton } from "../../../shared/ui/IconButton";
import { SlidersHorizontal } from "lucide-react";
import { ICON_SIZE } from "../../../shared/ui/iconSize";

interface DashboardAppearanceEditorProps {
  dashboard: Dashboard | null;
  /** F-096: called with the in-popover draft appearance whenever it changes while the popover is
   *  open (preset pick or manual color edit alike), and with `null` on close/cancel — lets a
   *  parent (e.g. `App.tsx`'s shell background, `PanelList.tsx`'s grid background) live-preview an
   *  unsaved pick instead of only reflecting it after Save. */
  onPreviewChange?: (appearance: DashboardAppearance | null) => void;
}

const WCAG_AA_THRESHOLD = 4.5;

/** The save error's id, referenced by Save's `aria-describedby` so a failed save is announced without moving focus. */
const ERROR_ID = "dashboard-appearance-editor-error";

/** Gap between the trigger and the panel. */
const TRIGGER_GAP = 8;

/** Where the mounted editor sits against its trigger so every control stays reachable (HEL-1756): below the trigger when
 *  it fits, above when that side has more room, else capped to the roomier side so it scrolls inside itself; right-aligned
 *  to the trigger but never closer than 8px to the left edge. With no layout (jsdom) it keeps the preferred side, uncapped. */
function placeAppearanceEditor(panel: HTMLElement, trigger: DOMRect): PortalPopoverPos {
  const chrome = panel.offsetHeight - panel.clientHeight;
  const natural = panel.scrollHeight === 0 ? 0 : panel.scrollHeight + chrome;
  const fit = fitPanelVertically(trigger, natural, window.innerHeight, {
    bottomInset: readBottomInset(panel),
    gap: TRIGGER_GAP,
    prefer: "below",
  });
  let right = window.innerWidth - trigger.right;
  const width = panel.getBoundingClientRect().width;
  if (width > 0) right = Math.max(0, Math.min(right, window.innerWidth - width - VIEWPORT_MARGIN));
  const maxHeight = Number.isFinite(fit.maxHeight) ? fit.maxHeight : undefined;
  return fit.side === "above"
    ? { bottom: fit.bottom, right, maxHeight }
    : { top: fit.top, right, maxHeight };
}

const EMPTY_IMAGE: ImageDraft = { uploadId: null, fit: "cover" };

const DEFAULT_GRADIENT: GradientDraft = {
  stops: [...DASHBOARD_GRADIENT_PRESETS[0].stops],
  direction: DASHBOARD_GRADIENT_PRESETS[0].direction,
};

export function DashboardAppearanceEditor({
  dashboard,
  onPreviewChange,
}: DashboardAppearanceEditorProps) {
  const dispatch = useAppDispatch();
  const { theme } = useTheme();
  const { triggerRef, panelRef, isOpen, placed, panelPos, handleOpen, close, reposition } =
    usePortalPopover<HTMLButtonElement>({ place: placeAppearanceEditor });
  const innerRef = useRef<HTMLDivElement>(null);
  // Raw appearance values — may legitimately be "transparent", not always a
  // hex string. `getColorInputValue` is applied only where a value actually
  // feeds a native `<input type="color">` (which can't render "transparent"),
  // never to this state itself; collapsing "transparent" into a fallback hex
  // here is exactly what made F-098 impossible (Save always wrote a color).
  const [background, setBackground] = useState<string>(defaultDashboardAppearance.background);
  const [gridBackground, setGridBackground] = useState<string>(
    defaultDashboardAppearance.gridBackground,
  );
  // HEL-2029 D7: the kind is explicit draft state (a Color pick with both colours transparent must stay Color); it is
  // derived from the saved appearance on open. A gradient or texture draft survives switching kinds back and forth.
  const [kind, setKind] = useState<EditorKind>("default");
  const [gradient, setGradient] = useState<GradientDraft>(DEFAULT_GRADIENT);
  const [texture, setTexture] = useState<CanvasTexture>("grain");
  const [image, setImage] = useState<ImageDraft>(EMPTY_IMAGE);
  const [isSaving, setIsSaving] = useState(false);
  // Same-tick guard: `isSaving` is a stale closure value for a second submit in the same tick.
  const savingRef = useRef(false);
  const [error, setError] = useState<string | null>(null);

  // Discards any unsaved preset/color pick and reverts to the dashboard's
  // actually-saved appearance.
  const resetDraftAppearance = useCallback(() => {
    setBackground(dashboard?.appearance.background ?? defaultDashboardAppearance.background);
    setGridBackground(
      dashboard?.appearance.gridBackground ?? defaultDashboardAppearance.gridBackground,
    );
    const saved = dashboard?.appearance;
    setKind(saved ? deriveEditorKind(saved) : "default");
    setGradient(
      saved?.canvas?.kind === "gradient"
        ? { stops: [...saved.canvas.stops], direction: saved.canvas.direction }
        : DEFAULT_GRADIENT,
    );
    setTexture(saved?.canvas?.kind === "texture" ? saved.canvas.texture : "grain");
    setImage(
      saved?.canvas?.kind === "image"
        ? { uploadId: saved.canvas.uploadId, fit: saved.canvas.fit }
        : EMPTY_IMAGE,
    );
    setError(null);
  }, [dashboard]);

  useEffect(() => {
    resetDraftAppearance();
    close();
  }, [resetDraftAppearance, close]);

  // F-030 — also reset on close itself (Escape, scrim click, or the trigger
  // toggle), not only when `dashboard` changes. Without this, dismissing the
  // popover without saving left the draft pick in place, so it reappeared as
  // "selected" the next time the popover reopened even though nothing had
  // actually been saved.
  useEffect(() => {
    if (!isOpen) {
      resetDraftAppearance();
    }
  }, [isOpen, resetDraftAppearance]);

  // F-096: live-preview the in-popover draft (preset pick or manual color edit) up to any parent
  // that wants to reflect it before Save — e.g. the app shell background, the panel grid
  // background. Reports `null` once the popover closes so the preview reverts to the dashboard's
  // actually-saved appearance.
  // The draft as it would be saved: only the Color kind carries colours, only a canvas kind carries a canvas (omitted,
  // never null, otherwise: the replace semantics of PATCH clear it).
  const draftAppearance = useMemo<DashboardAppearance>(() => {
    if (kind === "gradient") {
      return {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "gradient", stops: gradient.stops, direction: gradient.direction },
      };
    }
    if (kind === "texture") {
      return {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "texture", texture },
      };
    }
    if (kind === "image" && image.uploadId !== null) {
      return {
        background: "transparent",
        gridBackground: "transparent",
        canvas: { kind: "image", uploadId: image.uploadId, fit: image.fit },
      };
    }
    if (kind === "color") return { background, gridBackground };
    return { background: "transparent", gridBackground: "transparent" };
  }, [kind, gradient, texture, image, background, gridBackground]);

  useEffect(() => {
    if (!onPreviewChange) return;
    onPreviewChange(isOpen ? draftAppearance : null);
  }, [onPreviewChange, isOpen, draftAppearance]);

  // Re-fit when the content's height changes after open (the contrast warning appearing, a save error): the placement
  // caps the panel to its measured height, so it is measured again. Observes the uncapped inner wrapper (HEL-1756).
  useEffect(() => {
    const inner = innerRef.current;
    if (!isOpen || !inner || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(() => reposition());
    observer.observe(inner);
    return () => observer.disconnect();
  }, [isOpen, reposition]);

  // Move focus into the form once it is placed (HEL-1756 D14; a `visibility: hidden` panel cannot take focus). The hook's
  // `panelRef` makes it close when focus leaves trigger and panel together, and the form is portalled to the end of <body>,
  // so without this the first Tab after a keyboard open would leave both and close it.
  useLayoutEffect(() => {
    if (!isOpen || !placed) return;
    const panel = panelRef.current;
    const target =
      panel?.querySelector<HTMLElement>(".appearance-preset--selected") ??
      panel?.querySelector<HTMLElement>('button[aria-pressed="true"]') ??
      panel?.querySelector<HTMLElement>("button, input");
    target?.focus();
  }, [isOpen, placed, panelRef]);

  if (dashboard === null) {
    return null;
  }

  const dashboardId = dashboard.id;
  const appearance = draftAppearance;

  // The low-contrast note is about a flat colour; a gradient or texture is guarded by the scrim instead.
  const contrastRatio = kind === "color" ? getDashboardBgContrastRatio(theme, appearance) : null;
  const showContrastWarning = contrastRatio !== null && contrastRatio < WCAG_AA_THRESHOLD;

  // HEL-2083 D6: only the owner can attach an upload (the server enforces it); an editor grantee keeps a stored image.
  const isOwner = dashboard.accessRole !== "editor" && dashboard.accessRole !== "viewer";
  const hasStoredImage = dashboard.appearance.canvas?.kind === "image";
  const imageIncomplete = kind === "image" && image.uploadId === null;

  function changeKind(next: EditorKind) {
    if (next === "default") {
      setBackground("transparent");
      setGridBackground("transparent");
    }
    setKind(next);
  }

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    // Save is `aria-disabled` (not `disabled`) while saving so keyboard focus stays on it (HEL-1759); that makes this
    // guard, not the browser, what stops a second submit (the button, or Enter in a colour input).
    if (savingRef.current) return;
    if (imageIncomplete) {
      setError("Upload an image first.");
      return;
    }
    savingRef.current = true;
    setIsSaving(true);
    setError(null);

    try {
      await dispatch(
        updateDashboardAppearance({
          dashboardId,
          appearance,
        }),
      ).unwrap();
      close();
    } catch (rejected) {
      // A server message (the image-ownership 400, HEL-2083) is shown as is; the thunk's own fallback keeps the old copy.
      setError(
        typeof rejected === "string" && rejected !== APPEARANCE_UPDATE_FALLBACK
          ? rejected
          : "Failed to save dashboard appearance.",
      );
    } finally {
      savingRef.current = false;
      setIsSaving(false);
    }
  }

  function handleToggle() {
    if (isOpen) {
      close();
      return;
    }
    handleOpen();
  }

  const panel =
    isOpen && panelPos
      ? createPortal(
          <>
            <button type="button" className="popover__scrim" tabIndex={-1} onClick={close} />
            <form
              ref={(el) => {
                panelRef.current = el;
              }}
              className="popover__panel dashboard-appearance-editor__panel"
              onSubmit={handleSubmit}
              style={{
                position: "fixed",
                top: panelPos.top,
                bottom: panelPos.bottom,
                right: panelPos.right,
                left: "auto",
                maxHeight: panelPos.maxHeight,
                visibility: placed ? undefined : "hidden",
              }}
            >
              <div ref={innerRef} className="dashboard-appearance-editor__body">
                <div className="dashboard-appearance-editor__header">
                  <div className="dashboard-appearance-editor__title">
                    <span className="eyebrow dashboard-appearance-editor__label">
                      Dashboard appearance
                    </span>
                    <strong>{dashboard.name}</strong>
                  </div>
                </div>
                <DashboardBackgroundKindPicker
                  kind={kind}
                  onChange={changeKind}
                  showImage={isOwner || hasStoredImage}
                />
                {kind === "image" ? (
                  <DashboardImageBackgroundEditor
                    draft={image}
                    onChange={setImage}
                    canUpload={isOwner}
                  />
                ) : null}
                {kind === "gradient" ? (
                  <DashboardGradientEditor draft={gradient} onChange={setGradient} />
                ) : null}
                {kind === "texture" ? (
                  <DashboardTextureChooser texture={texture} onChange={setTexture} />
                ) : null}
                {kind === "color" ? (
                  <DashboardColorFields
                    background={background}
                    gridBackground={gridBackground}
                    onBackgroundChange={setBackground}
                    onGridBackgroundChange={setGridBackground}
                  />
                ) : null}
                {showContrastWarning && (
                  <p className="dashboard-appearance-editor__contrast-warning" role="alert">
                    Low contrast: text may be hard to read on this background.
                  </p>
                )}
                <div className="dashboard-appearance-editor__actions">
                  <button
                    type="submit"
                    className="dashboard-appearance-editor__save"
                    aria-disabled={isSaving || undefined}
                    aria-describedby={error ? ERROR_ID : undefined}
                  >
                    {isSaving ? "Saving..." : "Save dashboard style"}
                  </button>
                  <div id={ERROR_ID} aria-live="polite">
                    <InlineError error={error} />
                  </div>
                </div>
              </div>
            </form>
          </>,
          document.body,
        )
      : null;

  return (
    <div className="popover dashboard-appearance-editor">
      <IconButton
        ref={triggerRef}
        icon={<SlidersHorizontal size={ICON_SIZE.md} />}
        variant="secondary"
        size="sm"
        onClick={handleToggle}
        aria-expanded={isOpen}
        aria-label="Customize dashboard appearance"
      />
      {panel}
    </div>
  );
}
