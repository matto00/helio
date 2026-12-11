// HEL-2033 (design.md D5): dragging a pane handle must not re-render the steps list, the step editor or the preview table
// per pointer move, nor on the commit at release; the size lives in an external store the handles subscribe to.

import { act, cleanup, fireEvent, screen } from "@testing-library/react";

import {
  analyzePipeline,
  fetchRunHistory,
  fetchStepPreview,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
} from "../../services/pipelineService";
import { getPipelineWithDefinition } from "../../services/draftSaveService";
import { httpClient } from "../../../../services/httpClient";
import type { SourceSample } from "../../../sources/types/dataSource";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
} from "../pipelineSpineTestKit";

const renders = { spine: 0, editor: 0, preview: 0 };
jest.mock("./PipelineSpine", () => ({
  PipelineSpine: () => {
    renders.spine += 1;
    return <div data-testid="mock-spine" />;
  },
}));
jest.mock("../StepCardFocused", () => ({
  StepCardFocused: () => {
    renders.editor += 1;
    return <div data-testid="mock-editor" />;
  },
}));
jest.mock("./StepPreviewTable", () => ({
  StepPreviewTable: () => {
    renders.preview += 1;
    return <div data-testid="mock-preview" />;
  },
}));
jest.mock("../liveOutput/LiveOutputColumn", () => ({ LiveOutputColumn: () => null }));

jest.mock("../../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

jest.mock("../../services/pipelineService", () => ({
  fetchPipelines: jest.fn(),
  runPipeline: jest.fn(),
  fetchRunHistory: jest.fn(),
  getPipelineById: jest.fn(),
  getPipelineSteps: jest.fn(),
  updatePipeline: jest.fn(),
  updatePipelineStep: jest.fn(),
  createPipelineStep: jest.fn(),
  deletePipelineStep: jest.fn(),
  analyzePipeline: jest.fn(),
  fetchStepPreview: jest.fn(),
  getPipelineSchedule: jest.fn(),
  putPipelineSchedule: jest.fn(),
  deletePipelineSchedule: jest.fn(),
  getPipelineShapeCatalog: jest.fn(),
  getPipelineStepCatalog: jest.fn(),
  expandPipelineShape: jest.fn(),
  reorderPipelineSteps: jest.fn(),
  updatePipelineStepEnabled: jest.fn(),
  duplicatePipelineStep: jest.fn(),
  listPipelinePermissions: jest.fn(),
  grantPipelinePermission: jest.fn(),
  revokePipelinePermission: jest.fn(),
  addPipelineRoot: jest.fn(),
  removePipelineRoot: jest.fn(),
}));

jest.mock("../../services/outputService", () => ({
  ...jest.requireActual("../../services/outputService"),
  previewOutputs: jest.fn(),
}));

jest.mock("../../services/draftSaveService", () => ({
  ...jest.requireActual("../../services/draftSaveService"),
  getPipelineWithDefinition: jest.fn(),
  saveDraft: jest.fn(),
}));

jest.mock("../../../patchSets/services/patchSetService", () => ({
  undoPatchSet: jest.fn(),
}));

const SAMPLE: SourceSample = {
  rows: [{ date: "2026-09-01", status: "ok", duration_s: 100 }],
  capturedAt: "2026-10-19T00:00:00Z",
  sourceRowCount: 1,
  truncated: false,
  live: false,
};

let frames: FrameRequestCallback[] = [];

beforeAll(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
});

beforeEach(() => {
  window.localStorage.clear();
  frames = [];
  jest.spyOn(window, "requestAnimationFrame").mockImplementation((cb) => {
    frames.push(cb);
    return frames.length;
  });
  jest.mocked(httpClient.get).mockResolvedValue({ data: { columns: [], capabilities: {} } });
  jest.mocked(fetchRunHistory).mockResolvedValue([]);
  jest.mocked(getPipelineById).mockResolvedValue(SPINE_PIPELINE);
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  jest
    .mocked(getPipelineSchedule)
    .mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
  jest.mocked(getPipelineSteps).mockResolvedValue(threeSteps());
  jest.mocked(analyzePipeline).mockResolvedValue(analyzeFor(threeSteps()));
  jest.mocked(fetchStepPreview).mockResolvedValue({ rows: [{ date: "2026-09-14" }], rowCount: 1 });
  jest.mocked(getPipelineWithDefinition).mockResolvedValue({
    ...SPINE_PIPELINE,
    fingerprint: "v1:" + "a".repeat(64),
  } as never);
});

afterEach(() => {
  cleanup();
  jest.restoreAllMocks();
  jest.clearAllMocks();
});

function pointer(type: string, x: number, y = 0) {
  const event = new MouseEvent(type, { clientX: x, clientY: y, bubbles: true, button: 0 });
  Object.defineProperty(event, "pointerId", { value: 1 });
  return event;
}

async function renderSettled() {
  await renderSpinePageSettled(
    makeSpineStore({ samples: { "src-1": SAMPLE }, outputs: [], currentUserId: "u1" }),
  );
  await screen.findByTestId("mock-editor");
  await screen.findByTestId("mock-preview");
  return { ...renders };
}

describe("PipelineSpineLayout pane handles render cost (HEL-2033)", () => {
  it.each([
    ["Resize steps list", "x"],
    ["Resize step editor and preview", "y"],
    ["Resize output pane", "x"],
  ])("a drag of %s re-renders neither the list, the editor nor the preview", async (name, axis) => {
    const before = await renderSettled();
    const handle = screen.getByRole("separator", { name });
    fireEvent(handle, axis === "x" ? pointer("pointerdown", 100) : pointer("pointerdown", 0, 100));
    for (let i = 1; i <= 50; i += 1) {
      fireEvent(
        handle,
        axis === "x" ? pointer("pointermove", 100 + i) : pointer("pointermove", 0, 100 + i),
      );
    }
    act(() => {
      frames.splice(0).forEach((cb) => cb(0));
    });
    expect(renders).toEqual(before);
    fireEvent(handle, axis === "x" ? pointer("pointerup", 150) : pointer("pointerup", 0, 150));
    expect(renders).toEqual(before);
  });

  it("a keyboard commit re-renders neither the list, the editor nor the preview", async () => {
    const before = await renderSettled();
    const handle = screen.getByRole("separator", { name: "Resize steps list" });
    fireEvent.keyDown(handle, { key: "ArrowRight" });
    fireEvent.keyDown(handle, { key: "ArrowRight", shiftKey: true });
    expect(renders).toEqual(before);
    expect(window.localStorage.getItem("helio.pipelinePaneSizes.u1")).not.toBeNull();
  });

  it("applies a stored size to the body as a CSS property on first render", async () => {
    window.localStorage.setItem("helio.pipelinePaneSizes.u1", JSON.stringify({ spineWidth: 300 }));
    await renderSettled();
    const body = document.querySelector<HTMLElement>(".spine-body")!;
    expect(body.style.getPropertyValue("--pipeline-spine-size")).toBe("300px");
  });
});
