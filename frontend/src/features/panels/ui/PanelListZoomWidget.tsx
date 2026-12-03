/** The zoom out / in / reset control group of `PanelList` (moved verbatim out of its render). */
export function PanelListZoomWidget({
  zoomLevel,
  onZoomChange,
  onZoomReset,
}: {
  zoomLevel: number;
  onZoomChange: (delta: number) => void;
  onZoomReset: () => void;
}) {
  return (
    <div role="group" aria-label="Zoom controls" className="panel-list__zoom-widget">
      <button
        type="button"
        className="panel-list__zoom-button"
        aria-label="Zoom out"
        title="Zoom out"
        onClick={() => onZoomChange(-0.1)}
        disabled={zoomLevel <= 0.5}
      >
        −
      </button>
      <span className="panel-list__zoom-level">{Math.round(zoomLevel * 100)}%</span>
      <button
        type="button"
        className="panel-list__zoom-button"
        aria-label="Zoom in"
        title="Zoom in"
        onClick={() => onZoomChange(0.1)}
        disabled={zoomLevel >= 2.0}
      >
        +
      </button>
      <button
        type="button"
        className="panel-list__zoom-reset"
        aria-label="Reset zoom"
        title="Reset zoom"
        onClick={onZoomReset}
        disabled={zoomLevel === 1.0}
      >
        Reset
      </button>
    </div>
  );
}
