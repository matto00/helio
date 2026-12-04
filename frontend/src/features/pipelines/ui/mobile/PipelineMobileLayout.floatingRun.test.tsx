// HEL-1582: the phone pipeline page (at or below 768px) -- header, Steps / Preview / Runs tabs, the step list, the step
// sheet, the floating run pills and their clearance slot. jsdom has no `matchMedia`, so every case stubs the phone
// shell. The shared sheet primitive has its own tests (`shared/motion/BottomSheet.test.tsx`).
import { screen } from "@testing-library/react";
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
import { ACTIONS_HEIGHT_PROPERTY } from "./MobilePipelineActions";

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

describe("phone floating run pills", () => {
  it("float Dry run (opaque secondary) and the one accent Run pipeline; the draft slot is empty", async () => {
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

  it("publishes the bar's measured height as the body's bottom-clearance variable", async () => {
    const original = Object.getOwnPropertyDescriptor(HTMLElement.prototype, "offsetHeight");
    Object.defineProperty(HTMLElement.prototype, "offsetHeight", {
      configurable: true,
      get(this: HTMLElement) {
        return this.classList.contains("mobile-actions") ? 92 : 0;
      },
    });
    try {
      await renderSpinePageSettled();
      const page = document.querySelector(".pipeline-detail-page--mobile") as HTMLElement;
      expect(page.style.getPropertyValue(ACTIONS_HEIGHT_PROPERTY)).toBe("92px");
    } finally {
      if (original) Object.defineProperty(HTMLElement.prototype, "offsetHeight", original);
      else delete (HTMLElement.prototype as { offsetHeight?: number }).offsetHeight;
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
