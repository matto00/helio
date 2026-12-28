// HEL-1582: the phone pipeline page (at or below 768px) -- header, Steps / Preview / Runs tabs, the step list, the step
// sheet, the run pills and their draft-status slot. jsdom has no `matchMedia`, so every case stubs the phone
// shell. The shared sheet primitive has its own tests (`shared/motion/BottomSheet.test.tsx`).
import { fireEvent, screen } from "@testing-library/react";
import { httpClient } from "../../../../services/httpClient";
import {
  analyzePipeline,
  fetchRunHistory,
  fetchStepPreview,
  getPipelineById,
  getPipelineSchedule,
  getPipelineStepCatalog,
  getPipelineSteps,
} from "../../services/pipelineService";
import { installPhoneShell } from "../pipelineDetailPageTestUtils";
import { stubDialogMethods } from "../pipelineMobileTestKit";
import {
  SPINE_PIPELINE,
  analyzeFor,
  makeSpineStore,
  renderSpinePageSettled,
  threeSteps,
} from "../pipelineSpineTestKit";

jest.mock("../../../../services/httpClient", () =>
  require("../../test/PipelineMobileLayoutMockFactories").httpClientMock(),
);
jest.mock("../../../sources/services/dataSourceService", () =>
  require("../../test/PipelineMobileLayoutMockFactories").dataSourceServiceMock(),
);
jest.mock("../../services/pipelineService", () =>
  require("../../test/PipelineMobileLayoutMockFactories").pipelineServiceMock(),
);

const previewMock = jest.mocked(fetchStepPreview);
const historyMock = jest.mocked(fetchRunHistory);
const scheduleMock = jest.mocked(getPipelineSchedule);

let restorePhone: () => void;

beforeAll(() => stubDialogMethods());

beforeEach(() => {
  restorePhone = installPhoneShell();
  jest.mocked(httpClient.get).mockResolvedValue({ data: { rows: [], rowCount: 0 } });
  historyMock.mockResolvedValue([]);
  jest.mocked(getPipelineById).mockResolvedValue(SPINE_PIPELINE);
  jest.mocked(getPipelineStepCatalog).mockResolvedValue({ groups: [], steps: [] });
  jest.mocked(getPipelineSteps).mockResolvedValue(threeSteps());
  jest.mocked(analyzePipeline).mockResolvedValue(analyzeFor(threeSteps()));
  previewMock.mockResolvedValue({ rows: [{ date: "2026-09-14", status: "ok" }], rowCount: 12 });
  scheduleMock.mockRejectedValue({ isAxiosError: true, response: { status: 404 } });
});

afterEach(() => {
  restorePhone();
  jest.clearAllMocks();
});

describe("phone run pills", () => {
  it("offer Dry run (opaque secondary) and the one accent Run pipeline; the draft slot is empty", async () => {
    await renderSpinePageSettled();
    const dry = screen.getByRole("button", { name: "Dry run" });
    const run = screen.getByRole("button", { name: "Run pipeline" });
    expect(run).toHaveClass("mobile-pill--primary");
    expect(dry).not.toHaveClass("mobile-pill--primary");
    expect(dry).toBeEnabled();
    expect(run).toBeEnabled();
    const slot = document.querySelector('[data-slot="draft-status"]');
    expect(slot).not.toBeNull();
    expect(slot).toBeEmptyDOMElement();
    // No footer bar any more.
    expect(document.querySelector(".pipeline-detail-page__footer")).toBeNull();
  });

  it.each(["queued", "running"] as const)(
    "both pills are disabled while a run is %s",
    async (runStatus) => {
      await renderSpinePageSettled(makeSpineStore({ runStatus }));
      expect(screen.getByRole("button", { name: "Dry run" })).toBeDisabled();
      expect(screen.getByRole("button", { name: "Run pipeline" })).toBeDisabled();
    },
  );

  // HEL-2308: inside the scrolling body the strip takes no fixed height from the list; one instance keeps its live region.
  it("puts the one status strip first inside the tab body, on every tab", async () => {
    jest.mocked(analyzePipeline).mockResolvedValue(
      analyzeFor(threeSteps(), {
        costVerdict: { autoRunnable: false, stepCount: 3, reasons: [], canRun: true },
      }),
    );
    await renderSpinePageSettled();
    await screen.findByRole("button", { name: "Run to update" });
    const strip = document.querySelector(".spine-strip");
    for (const name of ["Preview", "Runs", "Steps"]) {
      fireEvent.click(screen.getByRole("tab", { name }));
      expect(document.querySelectorAll(".spine-strip")).toHaveLength(1);
      expect(document.querySelector(".mobile-body")?.firstElementChild).toBe(strip);
    }
  });
});

describe("phone layout retires the river", () => {
  it("renders no river, ribbon, footer, Outputs tab or desktop spine", async () => {
    await renderSpinePageSettled();
    for (const selector of [
      ".pipeline-detail-page__river",
      ".pipeline-detail-page__footer",
      ".pipeline-detail-header",
      ".pipeline-detail-page--spine",
    ]) {
      expect(document.querySelector(selector)).toBeNull();
    }
    expect(screen.queryByRole("tab", { name: /Outputs/ })).toBeNull();
  });
});
